package io.github.piresrenan.orderhub.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.BiPredicate;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * Why: a domain or application class that sees an adapter, or an adapter that knows another module's adapter, couples
 * the core to a technology or one module to another module's internals.
 * Covers: every class of src/main by the dependencies seen in the bytecode, and one test-only fixture per rule.
 * Prevents: domain or application code reaching an adapter, and adapters of different modules reaching each other (#78).
 */
class ModuleLayerRulesTest {

    private static final String ROOT = "io.github.piresrenan.orderhub";
    private static final String FIXTURE_ROOT = "io.github.piresrenan.orderhub.architecture.fixture";

    @Test
    void domainDoesNotSeeAnAdapter() {
        assertThat(violations(production(), ROOT, ModuleLayerRulesTest::domainSeesAdapter))
                .as("domain classes that depend on an adapter").isEmpty();
    }

    @Test
    void applicationDoesNotSeeAnAdapter() {
        assertThat(violations(production(), ROOT, ModuleLayerRulesTest::applicationSeesAdapter))
                .as("application classes that depend on an adapter").isEmpty();
    }

    @Test
    void adaptersOfDifferentModulesDoNotKnowEachOther() {
        assertThat(violations(production(), ROOT, ModuleLayerRulesTest::adapterSeesOtherAdapter))
                .as("adapters that depend on the adapter of another module").isEmpty();
    }

    @Test
    void aDomainClassThatSeesAnAdapterIsReported() {
        assertThat(violations(fixtures(), FIXTURE_ROOT, ModuleLayerRulesTest::domainSeesAdapter))
                .containsExactly(FIXTURE_ROOT + ".alpha.domain.DomainSeesAdapter -> "
                        + FIXTURE_ROOT + ".alpha.adapter.AlphaAdapter");
    }

    @Test
    void anApplicationClassThatSeesAnAdapterIsReported() {
        assertThat(violations(fixtures(), FIXTURE_ROOT, ModuleLayerRulesTest::applicationSeesAdapter))
                .containsExactly(FIXTURE_ROOT + ".alpha.application.ApplicationSeesAdapter -> "
                        + FIXTURE_ROOT + ".alpha.adapter.AlphaAdapter");
    }

    @Test
    void anAdapterThatSeesTheAdapterOfAnotherModuleIsReported() {
        assertThat(violations(fixtures(), FIXTURE_ROOT, ModuleLayerRulesTest::adapterSeesOtherAdapter))
                .containsExactly(FIXTURE_ROOT + ".beta.adapter.BetaAdapter -> "
                        + FIXTURE_ROOT + ".alpha.adapter.AlphaAdapter");
    }

    private static JavaClasses production() {
        return new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
    }

    private static JavaClasses fixtures() {
        return new ClassFileImporter().importPackages(FIXTURE_ROOT);
    }

    private static boolean domainSeesAdapter(String root, JavaClass[] fromTo) {
        return layer(root, fromTo[0], "domain") && layer(root, fromTo[1], "adapter")
                && module(root, fromTo[0]).equals(module(root, fromTo[1]));
    }

    private static boolean applicationSeesAdapter(String root, JavaClass[] fromTo) {
        return layer(root, fromTo[0], "application") && layer(root, fromTo[1], "adapter")
                && module(root, fromTo[0]).equals(module(root, fromTo[1]));
    }

    private static boolean adapterSeesOtherAdapter(String root, JavaClass[] fromTo) {
        return layer(root, fromTo[0], "adapter") && layer(root, fromTo[1], "adapter")
                && !module(root, fromTo[0]).equals(module(root, fromTo[1]));
    }

    private static List<String> violations(JavaClasses classes, String root,
            BiPredicate<String, JavaClass[]> rule) {
        return classes.stream()
                .flatMap(from -> from.getDirectDependenciesFromSelf().stream())
                .filter(dependency -> rule.test(root,
                        new JavaClass[] {dependency.getOriginClass(), dependency.getTargetClass()}))
                .map(dependency -> dependency.getOriginClass().getName() + " -> "
                        + dependency.getTargetClass().getName())
                .distinct().sorted().toList();
    }

    /** The module is the first package segment below the root; the layer is the second one. */
    private static boolean layer(String root, JavaClass type, String layer) {
        var segments = segments(root, type);
        return segments.length > 1 && segments[1].equals(layer);
    }

    private static String module(String root, JavaClass type) {
        var segments = segments(root, type);
        return segments.length > 0 ? segments[0] : "";
    }

    private static String[] segments(String root, JavaClass type) {
        var name = type.getPackageName();
        if (!name.startsWith(root + ".")) {
            return new String[0];
        }
        return name.substring(root.length() + 1).split("\\.");
    }
}
