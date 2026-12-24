package io.github.piresrenan.orderhub.orders.application.service;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.ReadBasePricesUseCase;
import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.ValidateOrderableVariantsCommand;
import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.ValidateOrderableVariantsUseCase;
import io.github.piresrenan.orderhub.inventory.application.port.in.CommitOrderInventoryCommand;
import io.github.piresrenan.orderhub.inventory.application.port.in.CommitOrderInventoryUseCase;
import io.github.piresrenan.orderhub.inventory.application.port.in.InventoryAllocationOutcome;
import io.github.piresrenan.orderhub.orders.application.idempotency.CreateOrderIdempotencyKeyReusedException;
import io.github.piresrenan.orderhub.orders.application.idempotency.CreateOrderRequestFingerprint;
import io.github.piresrenan.orderhub.orders.application.port.in.CreateOrderAllocationOutcome;
import io.github.piresrenan.orderhub.orders.application.port.in.CreateOrderCommand;
import io.github.piresrenan.orderhub.orders.application.port.in.CreateOrderExecutionKind;
import io.github.piresrenan.orderhub.orders.application.port.in.CreateOrderResult;
import io.github.piresrenan.orderhub.orders.application.port.in.CreateOrderUseCase;
import io.github.piresrenan.orderhub.orders.application.port.in.OrderPriceRejectedException;
import io.github.piresrenan.orderhub.orders.application.port.out.CreateOrderIdempotencyAcquisition;
import io.github.piresrenan.orderhub.orders.application.port.out.CreateOrderIdempotencyCompletion;
import io.github.piresrenan.orderhub.orders.application.port.out.CreateOrderIdempotencyRepository;
import io.github.piresrenan.orderhub.orders.application.port.out.OrderIdGenerator;
import io.github.piresrenan.orderhub.orders.application.port.out.OrderRepository;
import io.github.piresrenan.orderhub.orders.application.port.out.TransactionExecutor;
import io.github.piresrenan.orderhub.orders.domain.model.Order;
import io.github.piresrenan.orderhub.orders.domain.model.OrderItem;

/**
 * Coordinates durable idempotency, Order persistence, Catalog orderability and
 * Inventory commitment inside one physical transaction.
 */
public final class CreateOrderService
        implements CreateOrderUseCase {

    private final OrderRepository orderRepository;

    private final OrderIdGenerator orderIdGenerator;

    private final TransactionExecutor transactionExecutor;

    private final ValidateOrderableVariantsUseCase catalog;

    private final ReadBasePricesUseCase prices;

    private final CommitOrderInventoryUseCase inventory;

    private final CreateOrderIdempotencyRepository idempotency;

    public CreateOrderService(
            OrderRepository orderRepository,
            OrderIdGenerator orderIdGenerator,
            TransactionExecutor transactionExecutor,
            ValidateOrderableVariantsUseCase catalog,
            ReadBasePricesUseCase prices,
            CommitOrderInventoryUseCase inventory,
            CreateOrderIdempotencyRepository idempotency) {

        this.orderRepository =
                Objects.requireNonNull(
                        orderRepository,
                        "orderRepository");

        this.orderIdGenerator =
                Objects.requireNonNull(
                        orderIdGenerator,
                        "orderIdGenerator");

        this.transactionExecutor =
                Objects.requireNonNull(
                        transactionExecutor,
                        "transactionExecutor");

        this.catalog =
                Objects.requireNonNull(
                        catalog,
                        "catalog");

        this.prices =
                Objects.requireNonNull(
                        prices,
                        "prices");

        this.inventory =
                Objects.requireNonNull(
                        inventory,
                        "inventory");

        this.idempotency =
                Objects.requireNonNull(
                        idempotency,
                        "idempotency");
    }

    @Override
    public CreateOrderResult create(
            CreateOrderCommand command) {

        Objects.requireNonNull(
                command,
                "command");

        /*
         * Domain-level item validation remains outside the transaction.
         *
         * This preserves the existing rule that structurally invalid Orders do
         * not consume database transactions or durable idempotency identities.
         */
        var items =
                prepareItems(
                        command);

        validateAggregateInputs(
                command,
                items);

        var fingerprint =
                CreateOrderRequestFingerprint.from(
                        command);

        return transactionExecutor.execute(
                () ->
                        executeInsideTransaction(
                                command,
                                items,
                                fingerprint));
    }

    private CreateOrderResult executeInsideTransaction(
            CreateOrderCommand command,
            List<OrderItem> items,
            CreateOrderRequestFingerprint fingerprint) {

        var acquisition =
                Objects.requireNonNull(
                        idempotency.acquire(
                                command.tenantId(),
                                command.idempotencyKeyDigest(),
                                fingerprint),
                        "idempotency acquisition");

        return switch (acquisition) {

            case CreateOrderIdempotencyAcquisition.Acquired ignored ->
                    executeFirstAttempt(
                            command,
                            items,
                            fingerprint);

            case CreateOrderIdempotencyAcquisition.Replay replay ->
                    replay(
                            command,
                            replay.completion());

            case CreateOrderIdempotencyAcquisition.FingerprintConflict ignored ->
                    throw new CreateOrderIdempotencyKeyReusedException();
        };
    }

    private CreateOrderResult executeFirstAttempt(
            CreateOrderCommand command,
            List<OrderItem> items,
            CreateOrderRequestFingerprint fingerprint) {

        /*
         * The durable idempotency identity is already owned at this point.
         *
         * Catalog locks remain before Inventory mutation, preserving the global
         * OH-011 lock ordering. The price is read before the Order is written
         * because the application account may only insert Orders, never update
         * them.
         */
        var variantIds =
                items.stream()
                        .map(OrderItem::variantId)
                        .toList();

        catalog.validate(
                new ValidateOrderableVariantsCommand(
                        command.tenantId(),
                        variantIds));

        /*
         * An Order ID is generated only for the transaction that won first
         * execution and passed the Catalog.
         */
        var order =
                Order.create(
                        orderIdGenerator.generate(),
                        command.tenantId(),
                        command.customerId(),
                        items);

        if (command.currencyCode() != null) {
            order =
                    price(
                            command,
                            order,
                            variantIds);
        }

        var persistedOrder =
                orderRepository.save(
                        order);

        var inventoryOutcome =
                inventory.commit(
                        new CommitOrderInventoryCommand(
                                persistedOrder.tenantId(),
                                persistedOrder.id(),
                                persistedOrder.items()
                                        .stream()
                                        .map(item ->
                                                new CommitOrderInventoryCommand.Demand(
                                                        item.variantId(),
                                                        item.quantity()))
                                        .toList()));

        var allocationOutcome =
                mapAllocationOutcome(
                        inventoryOutcome);

        var completion =
                new CreateOrderIdempotencyCompletion(
                        persistedOrder.id(),
                        persistedOrder.status(),
                        allocationOutcome);

        /*
         * Completion is written last but still inside the same physical
         * transaction as Order/Catalog/Inventory effects.
         *
         * Any failure before commit therefore removes PROCESSING together with
         * all business effects.
         */
        idempotency.complete(
                command.tenantId(),
                command.idempotencyKeyDigest(),
                fingerprint,
                completion);

        return new CreateOrderResult(
                persistedOrder,
                allocationOutcome,
                CreateOrderExecutionKind.FIRST_EXECUTION);
    }

    private Order price(
            CreateOrderCommand command,
            Order order,
            List<UUID> variantIds) {

        var unitPrices =
                prices.basePrices(
                        command.tenantId(),
                        command.currencyCode(),
                        variantIds);

        if (!unitPrices.keySet().containsAll(variantIds)) {
            throw new OrderPriceRejectedException(
                    OrderPriceRejectedException.Reason.PRICE_UNAVAILABLE);
        }

        var total =
                BigInteger.ZERO;

        var priced =
                new ArrayList<OrderItem>(order.items().size());

        for (var item : order.items()) {
            long unitPrice =
                    unitPrices.get(item.variantId());

            total =
                    total.add(
                            BigInteger.valueOf(unitPrice)
                                    .multiply(BigInteger.valueOf(item.quantity())));

            priced.add(
                    new OrderItem(item.variantId(), item.quantity(), unitPrice));
        }

        if (total.compareTo(BigInteger.valueOf(Order.MAX_EXACT_JSON_INTEGER)) > 0) {
            throw new OrderPriceRejectedException(
                    OrderPriceRejectedException.Reason.ORDER_TOTAL_TOO_LARGE);
        }

        if (total.longValueExact() != command.expectedTotalMinorUnits()) {
            throw new OrderPriceRejectedException(
                    OrderPriceRejectedException.Reason.ORDER_TOTAL_CHANGED);
        }

        return order.priced(
                command.currencyCode(),
                total.longValueExact(),
                priced);
    }

    private CreateOrderResult replay(
            CreateOrderCommand command,
            CreateOrderIdempotencyCompletion completion) {

        /*
         * The date and the frozen price exist only in the stored Order, so a
         * replay returns what was persisted, whatever prices are now.
         */
        var order =
                orderRepository.findById(
                                command.tenantId(),
                                completion.orderId())
                        .orElseThrow(() ->
                                new IllegalStateException(
                                        "Completed Order is missing"));

        return new CreateOrderResult(
                order,
                completion.allocationOutcome(),
                CreateOrderExecutionKind.REPLAY);
    }

    private static List<OrderItem> prepareItems(
            CreateOrderCommand command) {

        var commandItems =
                Objects.requireNonNull(
                        command.items(),
                        "command.items");

        return commandItems
                .stream()
                .map(item -> {

                    if (item == null) {
                        throw new IllegalArgumentException(
                                "Order items must not contain null values");
                    }

                    return new OrderItem(
                            item.variantId(),
                            item.quantity());
                })
                .toList();
    }

    private static void validateAggregateInputs(
            CreateOrderCommand command,
            List<OrderItem> items) {

        if (command.tenantId() == null) {
            throw new IllegalArgumentException(
                    "Tenant id is required");
        }

        if (command.customerId() == null) {
            throw new IllegalArgumentException(
                    "Customer id is required");
        }

        if (items.isEmpty()) {
            throw new IllegalArgumentException(
                    "Order must contain at least one item");
        }
    }

    private static CreateOrderAllocationOutcome mapAllocationOutcome(
            InventoryAllocationOutcome inventoryOutcome) {

        if (inventoryOutcome == null) {

            throw new IllegalStateException(
                    "Inventory allocation outcome is required");
        }

        return switch (inventoryOutcome) {
            case FULLY_ALLOCATED ->
                    CreateOrderAllocationOutcome.FULLY_ALLOCATED;
            case PARTIALLY_BACKORDERED ->
                    CreateOrderAllocationOutcome.PARTIALLY_BACKORDERED;
            case FULLY_BACKORDERED ->
                    CreateOrderAllocationOutcome.FULLY_BACKORDERED;
        };
    }
}
