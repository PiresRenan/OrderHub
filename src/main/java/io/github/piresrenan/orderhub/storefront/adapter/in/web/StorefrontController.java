package io.github.piresrenan.orderhub.storefront.adapter.in.web;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.piresrenan.orderhub.security.application.model.TrustedActorContext;
import io.github.piresrenan.orderhub.storefront.application.port.in.ReadStorefrontUseCase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

/** What a Customer may see before ordering (ADR-0032). Every success is {@code no-store}. */
@RestController
@Tag(name = "Storefront", description = "Customer self-service accounts and catalog.")
public final class StorefrontController {

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final String TENANT_DESCRIPTION = "Active Tenant selector, validated against the authenticated "
            + "internal identity, active membership and Tenant state.";

    private final ReadStorefrontUseCase storefront;

    public StorefrontController(ReadStorefrontUseCase storefront) {
        this.storefront = storefront;
    }

    /** One Customer account of the caller. */
    @Schema(name = "StorefrontCustomerAccount")
    record Account(
            @Schema(description = "Customer identifier.", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID customerId,
            @Schema(description = "The company's code for the Customer.", requiredMode = Schema.RequiredMode.REQUIRED)
            String reference) {
    }

    /** The accounts of the caller. */
    @Schema(name = "StorefrontCustomerAccounts")
    record Accounts(
            @Schema(description = "At most 100 accounts, ordered by Customer identifier.", requiredMode = Schema.RequiredMode.REQUIRED)
            List<Account> items) {
    }

    /** One Variant that may be ordered. */
    @Schema(name = "StorefrontVariant")
    record Variant(
            @Schema(description = "Variant identifier, the one an Order names.", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID variantId,
            @Schema(description = "Product identifier.", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID productId,
            @Schema(description = "Stock keeping unit.", requiredMode = Schema.RequiredMode.REQUIRED)
            String sku,
            @Schema(description = "Product name.", requiredMode = Schema.RequiredMode.REQUIRED)
            String productName,
            @Schema(description = "Variant name.", requiredMode = Schema.RequiredMode.REQUIRED)
            String variantName,
            @Schema(description = "Base price of one unit now, in minor units.", type = "integer", types = {"integer"}, format = "int64", requiredMode = Schema.RequiredMode.REQUIRED)
            long unitPriceMinorUnits,
            @Schema(description = "Currency of the price.", requiredMode = Schema.RequiredMode.REQUIRED)
            String currencyCode,
            @Schema(description = "Whether an Order of one unit would be accepted now. A hint, not a reservation.", requiredMode = Schema.RequiredMode.REQUIRED)
            boolean available) {
    }

    /** One page of Variants. */
    @Schema(name = "StorefrontVariantPage")
    record Page(
            @Schema(description = "Variants, ordered by identifier. A page may be empty and still have a next one.", requiredMode = Schema.RequiredMode.REQUIRED)
            List<Variant> items,
            @Schema(description = "Cursor of the next page; only null says the walk has ended.", types = {"string", "null"}, format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID nextAfterId) {
    }

    @Operation(
            operationId = "storefrontCustomerAccounts",
            summary = "List the caller's Customer accounts",
            description = "Returns the Customer accounts linked to the authenticated User in the Tenant, at most 100. "
                    + "It needs an active membership and no permission; without accounts the list is empty.",
            parameters = @Parameter(name = "X-Tenant-Id", in = ParameterIn.HEADER, required = true,
                    description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")))
    @ApiResponse(responseCode = "200", description = "The accounts.",
            headers = @Header(name = "Cache-Control", description = "no-store", schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = Accounts.class)))
    @GetMapping(value = "/storefront/customer-accounts", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Accounts> accounts(@Parameter(hidden = true) TrustedActorContext actorContext) {
        var accounts = storefront.accounts(actorContext.userId(), actorContext.tenantId());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new Accounts(accounts.stream()
                        .map(account -> new Account(account.customerId(), account.reference()))
                        .toList()));
    }

    @Operation(
            operationId = "storefrontVariants",
            summary = "List what a Customer may order",
            description = "Returns ACTIVE Variants of ACTIVE Products that have a price in the currency. The actor "
                    + "must hold CUSTOMER_CATALOG_VIEW and be bound to the Customer; an absent Customer and a "
                    + "Customer of someone else are the same 403. A page examines at most limit Variants, so it may "
                    + "hold fewer items, or none, and still have a next page: only a null nextAfterId ends the walk.",
            parameters = @Parameter(name = "X-Tenant-Id", in = ParameterIn.HEADER, required = true,
                    description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")))
    @ApiResponse(responseCode = "200", description = "One page of Variants.",
            headers = @Header(name = "Cache-Control", description = "no-store", schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = Page.class)))
    @ApiResponse(responseCode = "400", description = "The page size, the currency or a selector is invalid.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "The Customer is not one the actor may read.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @GetMapping(value = "/storefront/variants", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Page> variants(
            @Parameter(hidden = true) TrustedActorContext actorContext,
            @Parameter(description = "Customer bound to the authenticated actor.", schema = @Schema(type = "string", format = "uuid"))
            @RequestParam UUID customerId,
            @Parameter(description = "Currency of the prices.", schema = @Schema(type = "string", pattern = "^[A-Z]{3}$"))
            @RequestParam String currency,
            @Parameter(description = "Most Variants the page examines.", schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = "50") int limit,
            @Parameter(description = "Exclusive cursor: the nextAfterId of the previous page.", schema = @Schema(type = "string", format = "uuid"))
            @RequestParam(required = false) UUID afterId) {
        if (limit < 1 || limit > ReadStorefrontUseCase.MAXIMUM_LIMIT || !CURRENCY.matcher(currency).matches()) {
            throw new StorefrontRequestInvalidException();
        }
        var page = storefront.variants(actorContext.userId(), actorContext.tenantId(), customerId, currency, afterId,
                limit);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new Page(page.items().stream()
                        .map(item -> new Variant(item.variantId(), item.productId(), item.sku(), item.productName(),
                                item.variantName(), item.unitPriceMinorUnits(), item.currencyCode(), item.available()))
                        .toList(), page.nextAfterId()));
    }
}
