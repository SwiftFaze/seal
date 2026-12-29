package dev.seal

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses

@AnalyzeClasses(packages = ["dev.seal"])
class ArchitectureTest {
    @ArchTest
    fun domainKnowsNothingOfFrameworksOrStorage(classes: JavaClasses) {
        noClasses()
            .that()
            .resideInAPackage("dev.seal.domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("org.springframework..", "java.sql..", "dev.seal.store..", "dev.seal.service..", "dev.seal.web..")
            .check(classes)
    }

    @ArchTest
    fun nothingBelowTheWebLayerReachesUp(classes: JavaClasses) {
        noClasses()
            .that()
            .resideInAnyPackage("dev.seal.store..", "dev.seal.service..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("dev.seal.web..")
            .check(classes)
        noClasses()
            .that()
            .resideInAPackage("dev.seal.store..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("dev.seal.service..")
            .check(classes)
    }
}
