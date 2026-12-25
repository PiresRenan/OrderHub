package io.github.piresrenan.orderhub.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * Why: code that nothing calls keeps its tests passing and its cost forever, and hides what the product exposes.
 * Covers: every class of src/main, other than the Spring entry points, by the dependencies seen in the bytecode.
 * Prevents: a class, port or policy that was left behind when its last caller was removed (#78).
 *
 * <p>Configuration, controllers, listeners and tasks are entry points that the framework calls, so they need no
 * caller. Only top-level classes are checked, and a class that only its own nested types use counts as unused.</p>
 */
class UnusedProductionClassesTest {

    private static final Set<String> ENTRY_POINT_ANNOTATIONS = Set.of(
            "org.springframework.context.annotation.Configuration",
            "org.springframework.boot.autoconfigure.SpringBootApplication",
            "org.springframework.stereotype.Controller",
            "org.springframework.web.bind.annotation.RestController",
            "org.springframework.web.bind.annotation.RestControllerAdvice",
            "org.springframework.web.bind.annotation.ControllerAdvice",
            "org.springframework.stereotype.Component",
            "org.springframework.stereotype.Service");

    private static final Set<String> ENTRY_POINT_METHOD_ANNOTATIONS = Set.of(
            "org.springframework.context.event.EventListener",
            "org.springframework.transaction.event.TransactionalEventListener",
            "org.springframework.modulith.ApplicationModuleListener",
            "org.springframework.scheduling.annotation.Scheduled");

    private static final Set<String> ENTRY_POINT_INTERFACES = Set.of(
            "org.springframework.boot.CommandLineRunner",
            "org.springframework.boot.ApplicationRunner",
            // Loaded by name from META-INF/spring.factories.
            "org.springframework.boot.EnvironmentPostProcessor",
            "org.springframework.boot.diagnostics.FailureAnalyzer");

    @Test
    void everyProductionClassIsUsedByAnotherClassOrIsAnEntryPoint() {
        var classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("io.github.piresrenan.orderhub");

        assertThat(unused(classes)).as("production classes that no other class uses").isEmpty();
    }

    @Test
    void aClassThatNothingUsesIsReported() {
        var classes = new ClassFileImporter().importClasses(OrphanFixture.class, UsedFixture.class, CallerFixture.class);

        assertThat(unused(classes)).contains(OrphanFixture.class.getName(), CallerFixture.class.getName())
                .doesNotContain(UsedFixture.class.getName());
    }

    static List<String> unused(JavaClasses classes) {
        return classes.stream().filter(type -> type.getEnclosingClass().isEmpty() && !type.isAnonymousClass())
                .filter(type -> !type.getName().endsWith("package-info"))
                .filter(type -> !isEntryPoint(type))
                .filter(type -> type.getDirectDependenciesToSelf().stream()
                        .noneMatch(dependency -> !sameTopLevel(dependency.getOriginClass(), type)))
                .map(JavaClass::getName).sorted().collect(Collectors.toList());
    }

    private static boolean isEntryPoint(JavaClass type) {
        var holder = type;
        {
            if (holder.getAnnotations().stream().anyMatch(annotation -> ENTRY_POINT_ANNOTATIONS.contains(annotation.getRawType().getName())
                    || annotation.getRawType().getAnnotations().stream()
                            .anyMatch(meta -> ENTRY_POINT_ANNOTATIONS.contains(meta.getRawType().getName())))
                    || holder.getMethods().stream().anyMatch(method -> method.getAnnotations().stream()
                            .anyMatch(annotation -> ENTRY_POINT_METHOD_ANNOTATIONS.contains(annotation.getRawType().getName())))
                    || holder.getAllRawInterfaces().stream().anyMatch(face -> ENTRY_POINT_INTERFACES.contains(face.getName()))) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameTopLevel(JavaClass origin, JavaClass type) {
        return topLevel(origin).equals(topLevel(type));
    }

    private static String topLevel(JavaClass type) {
        var current = type;
        while (current.getEnclosingClass().isPresent()) {
            current = current.getEnclosingClass().get();
        }
        return current.getName();
    }
}

/** Fixture: nothing uses it. */
class OrphanFixture {
}

/** Fixture: used by {@link CallerFixture}. */
class UsedFixture {
}

/** Fixture: uses {@link UsedFixture}, and nothing uses it. */
class CallerFixture {
    final UsedFixture used = new UsedFixture();
}
