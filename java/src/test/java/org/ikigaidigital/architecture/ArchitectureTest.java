package org.ikigaidigital.architecture;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

class ArchitectureTest {
    private static final DescribedPredicate<JavaClass> DOMAIN = resideInAPackage("org.ikigaidigital.domain..");
    private static final DescribedPredicate<JavaClass> APPLICATION = resideInAPackage("org.ikigaidigital.application..");
    private static final DescribedPredicate<JavaClass> JAVA = resideInAPackage("java..");

    private static final JavaClasses PRODUCTION_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("org.ikigaidigital");

    @Test
    void domainDependsOnlyOnJavaAndDomain() {
        classes().that(DOMAIN)
                .should().onlyDependOnClassesThat(JAVA.or(DOMAIN))
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void applicationDependsOnlyOnJavaDomainAndApplication() {
        classes().that(APPLICATION)
                .should().onlyDependOnClassesThat(JAVA.or(DOMAIN).or(APPLICATION))
                .check(PRODUCTION_CLASSES);
    }
}
