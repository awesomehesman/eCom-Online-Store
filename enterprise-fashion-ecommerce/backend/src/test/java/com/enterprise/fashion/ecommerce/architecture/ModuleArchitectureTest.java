package com.enterprise.fashion.ecommerce.architecture;

import java.util.List;
import java.util.stream.Stream;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ModuleArchitectureTest {

    private static final String ROOT_PACKAGE = "com.enterprise.fashion.ecommerce";
    private static final String SHARED_PACKAGE = ROOT_PACKAGE + ".shared";
    private static final String BOOTSTRAP_CLASS =
            ROOT_PACKAGE + ".EnterpriseFashionEcommerceApplication";

    private static final List<String> BUSINESS_MODULE_SEGMENTS = List.of(
            "identity",
            "customer",
            "product",
            "category",
            "inventory",
            "pricing",
            "cart",
            "checkout",
            "payment",
            "order",
            "shipping",
            "notifications",
            "cms",
            "administration",
            "reporting",
            "search",
            "returns");

    private static final JavaClasses PRODUCTION_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(ROOT_PACKAGE);

    @Test
    void searchUsesProductApplicationContractAndHasNoProductionComposition() {
        noClasses().that().resideInAPackage(ROOT_PACKAGE + ".search..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        ROOT_PACKAGE + ".product.adapter..", ROOT_PACKAGE + ".product.domain..",
                        ROOT_PACKAGE + ".product.application.persistence..", ROOT_PACKAGE + ".product.application.port..",
                        "..springframework.jdbc..", "java.sql..")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage(ROOT_PACKAGE + ".search..")
                .should().dependOnClassesThat().resideInAPackage(ROOT_PACKAGE + ".search..")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void controlledRegistrationFoundationsRemainUnwiredAndOwnerLocal() {
        noClasses().that().resideOutsideOfPackage(ROOT_PACKAGE + ".customer..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        ROOT_PACKAGE + ".customer.application.port.out..",
                        ROOT_PACKAGE + ".customer.adapter.out.persistence..")
                .check(PRODUCTION_CLASSES);
        noClasses().that().haveNameNotMatching(".*\\.ClosedPasswordScreening(\\$.*)?")
                .should().dependOnClassesThat().haveNameMatching(".*\\.ClosedPasswordScreening(\\$.*)?")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void durableRegistrationIntentsHaveNoProductionComposition() {
        noClasses().should().dependOnClassesThat().haveSimpleName("DurableRegistrationIntents")
                .check(PRODUCTION_CLASSES);
        noClasses().should().dependOnClassesThat().haveSimpleName("JdbcRegistrationIntentAdapter")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void pricingConsumesOnlyTheExportedProductEvidenceContract() {
        noClasses().that().resideInAPackage(ROOT_PACKAGE + ".pricing..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        ROOT_PACKAGE + ".product.domain..", ROOT_PACKAGE + ".product.adapter..",
                        ROOT_PACKAGE + ".product.config..", ROOT_PACKAGE + ".product.application.persistence..",
                        ROOT_PACKAGE + ".product.application.port..", ROOT_PACKAGE + ".product.application.usecase..",
                        ROOT_PACKAGE + ".product.application.administration..", ROOT_PACKAGE + ".product.application.evidence..",
                        ROOT_PACKAGE + ".product.application.catalogue..", ROOT_PACKAGE + ".product.application.visibility..")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void controlledStockIsOwnerLocalAndUnavailableToProductionComposition() {
        String inventory = ROOT_PACKAGE + ".inventory";
        noClasses().that().resideOutsideOfPackage(inventory + "..")
                .should().dependOnClassesThat().resideInAnyPackage(inventory + ".adapter..",
                        inventory + ".application.port.out..", inventory + ".application.usecase..")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideInAnyPackage(inventory + ".config..", ROOT_PACKAGE + ".product.adapter.in.web..")
                .should().dependOnClassesThat().haveSimpleName("InitializeStock")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideInAPackage(inventory + "..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT_PACKAGE + ".product.domain..",
                        ROOT_PACKAGE + ".product.adapter..", ROOT_PACKAGE + ".product.config..",
                        ROOT_PACKAGE + ".product.application.persistence..", ROOT_PACKAGE + ".product.application.port..",
                        ROOT_PACKAGE + ".product.application.usecase..", ROOT_PACKAGE + ".pricing..")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void controlledCheckoutHasNoOwnerInternalsOrProductionComposition() {
        String checkout = ROOT_PACKAGE + ".checkout..";
        noClasses().that().resideInAPackage(checkout)
                .should().dependOnClassesThat().resideInAnyPackage(ROOT_PACKAGE + ".cart..",
                        ROOT_PACKAGE + ".product..", ROOT_PACKAGE + ".pricing..", ROOT_PACKAGE + ".inventory..",
                        ROOT_PACKAGE + ".identity..", ROOT_PACKAGE + ".customer..")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage(checkout)
                .should().dependOnClassesThat().resideInAPackage(checkout)
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void controlledCategoryIsOwnerLocalAndHasNoCrossOwnerDependencies() {
        String category = ROOT_PACKAGE + ".category";
        // Category has no production composition outside itself, except for Search using the Category-owned API
        noClasses().that().resideOutsideOfPackage(category + "..")
                .and().resideOutsideOfPackage(ROOT_PACKAGE + ".search..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        category + ".domain..", category + ".adapter..",
                        category + ".application.port.out..", category + ".application.operation..",
                        category + ".application.query..")
                .as("Category internals remain owner-local and have no production composition (except Search using the API)")
                .check(PRODUCTION_CLASSES);
        // Search may only depend on category.application.api, not on Category internals
        noClasses().that().resideInAPackage(ROOT_PACKAGE + ".search..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        category + ".domain..", category + ".adapter..",
                        category + ".application.port.out..", category + ".application.operation..",
                        category + ".application.query..")
                .as("Search may only use the Category-owned API, not Category internals")
                .check(PRODUCTION_CLASSES);
        // Category has no cross-owner dependencies
        noClasses().that().resideInAPackage(category + "..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        ROOT_PACKAGE + ".product..", ROOT_PACKAGE + ".pricing..",
                        ROOT_PACKAGE + ".inventory..", ROOT_PACKAGE + ".identity..",
                        ROOT_PACKAGE + ".customer..", ROOT_PACKAGE + ".search..",
                        ROOT_PACKAGE + ".cart..", ROOT_PACKAGE + ".checkout..")
                .as("Category has no cross-owner dependencies")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void cartIntentHasNoCrossOwnerDependencyOrProductionComposition() {
        noClasses().that().resideInAPackage(ROOT_PACKAGE + ".cart..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT_PACKAGE + ".product..",
                        ROOT_PACKAGE + ".pricing..", ROOT_PACKAGE + ".inventory..", ROOT_PACKAGE + ".identity..",
                        ROOT_PACKAGE + ".customer..")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage(ROOT_PACKAGE + ".cart..")
                .should().dependOnClassesThat().resideInAPackage(ROOT_PACKAGE + ".cart..")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void reservationsHaveNoProductionCompositionOrPublicEntryPoint() {
        noClasses().should().dependOnClassesThat().haveSimpleName("ManageStockReservations")
                .check(PRODUCTION_CLASSES);
        noClasses().should().dependOnClassesThat().haveSimpleName("PostgresReservationPersistenceAdapter")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void commercialProductDetailHasNoPricingOrInventoryInternalsOrNormalStartupWiring() {
        noClasses().that().resideInAPackage(ROOT_PACKAGE + ".product..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        ROOT_PACKAGE + ".pricing..", ROOT_PACKAGE + ".inventory..")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideInAPackage(ROOT_PACKAGE + "..config..")
                .should().dependOnClassesThat().haveSimpleName("CommercialProductDetail")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void exportedProductEvidenceContractContainsNoDomainPersistenceFrameworkOrPricingTypes() {
        noClasses().that().resideInAPackage(ROOT_PACKAGE + ".product.application.api..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        ROOT_PACKAGE + ".product.domain..", ROOT_PACKAGE + ".product.adapter..",
                        ROOT_PACKAGE + ".pricing..", "org.springframework..", "java.sql..")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void publicProductCatalogueDoesNotDependOnInternalAdministrationQueriesOrViews() {
        noClasses()
                .that().resideInAnyPackage(ROOT_PACKAGE + ".product.adapter.in.web..",
                        ROOT_PACKAGE + ".product.application.catalogue..")
                .should().dependOnClassesThat().resideInAPackage(ROOT_PACKAGE + ".product.application.administration..")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void productionCodeExistsForArchitectureValidation() {
        assertFalse(PRODUCTION_CLASSES.isEmpty(), "Architecture checks require production classes");
    }

    @Test
    void productionClassesStayWithinTheBootstrapOrGovernedModules() {
        String[] permittedPackages = Stream.concat(
                        Stream.of(ROOT_PACKAGE),
                        Stream.concat(
                                BUSINESS_MODULE_SEGMENTS.stream()
                                        .map(segment -> ROOT_PACKAGE + "." + segment + ".."),
                                Stream.of(SHARED_PACKAGE + "..")))
                .toArray(String[]::new);

        classes()
                .that()
                .resideInAPackage(ROOT_PACKAGE + "..")
                .should()
                .resideInAnyPackage(permittedPackages)
                .as("production classes stay in the root bootstrap package or a governed Module package")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void theRootPackageContainsOnlyTheApplicationBootstrap() {
        classes()
                .that()
                .resideInAPackage(ROOT_PACKAGE)
                .should()
                .haveFullyQualifiedName(BOOTSTRAP_CLASS)
                .as("the canonical root package contains only the Spring Boot application bootstrap")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void domainCodeDoesNotDependOnFrameworksOrOutwardImplementations() {
        noClasses()
                .that()
                .resideInAPackage(ROOT_PACKAGE + "..domain..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "org.springframework..",
                        "org.flywaydb..",
                        "org.postgresql..",
                        "com.azure..",
                        "java.sql..",
                        "javax.sql..",
                        "jakarta.persistence..",
                        ROOT_PACKAGE + "..adapter..",
                        ROOT_PACKAGE + "..config..")
                .allowEmptyShould(true)
                .as("Domain code remains independent of frameworks, persistence, Adapters, and configuration")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void loginEmailPreparationDependsOnlyOnBasicJavaAndItsOwnType() {
        classes()
                .that()
                .haveFullyQualifiedName(ROOT_PACKAGE + ".identity.domain.model.CustomerLoginEmailInput")
                .should()
                .onlyDependOnClassesThat()
                .resideInAnyPackage(
                        "java.lang",
                        "java.lang.invoke",
                        "java.util",
                        "java.util.function",
                        "java.util.stream",
                        ROOT_PACKAGE + ".identity.domain.model")
                .as("Login email preparation has no infrastructure, security, web, or IDNA dependencies")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void prospectivePasswordPreparationDependsOnlyOnJavaAndItsOwnType() {
        classes()
                .that()
                .haveFullyQualifiedName(ROOT_PACKAGE + ".identity.domain.model.PreparedProspectiveCustomerPassword")
                .should()
                .onlyDependOnClassesThat()
                .resideInAnyPackage(
                        "java.lang",
                        "java.text",
                        ROOT_PACKAGE + ".identity.domain.model")
                .as("Prospective password preparation has no framework, persistence, HTTP or external dependencies")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void applicationCodeDoesNotDependOnConcreteAdapters() {
        noClasses()
                .that()
                .resideInAPackage(ROOT_PACKAGE + "..application..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(ROOT_PACKAGE + "..adapter..")
                .allowEmptyShould(true)
                .as("Application code does not depend on concrete Adapters")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void domainAndApplicationCodeDoNotDependOnConfigurationOrBootstrap() {
        noClasses()
                .that()
                .resideInAnyPackage(
                        ROOT_PACKAGE + "..domain..",
                        ROOT_PACKAGE + "..application..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(ROOT_PACKAGE + "..config..")
                .orShould()
                .dependOnClassesThat()
                .haveFullyQualifiedName(BOOTSTRAP_CLASS)
                .allowEmptyShould(true)
                .as("Domain and Application code do not depend on configuration or bootstrap implementation")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void domainAndApplicationCodeDoNotDependOnPersistenceTechnology() {
        noClasses()
                .that()
                .resideInAnyPackage(
                        ROOT_PACKAGE + "..domain..",
                        ROOT_PACKAGE + "..application..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "org.springframework.data..",
                        "org.springframework.jdbc..",
                        "org.postgresql..",
                        "org.flywaydb..",
                        "java.sql..",
                        "javax.sql..",
                        "jakarta.persistence..",
                        ROOT_PACKAGE + "..adapter..persistence..")
                .allowEmptyShould(true)
                .as("Domain and Application code remain independent of persistence technology")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void modulesDoNotDependOnAnotherModulesInternalImplementation() {
        for (String targetModule : BUSINESS_MODULE_SEGMENTS) {
            String[] otherModules = BUSINESS_MODULE_SEGMENTS.stream()
                    .filter(module -> !module.equals(targetModule))
                    .map(module -> ROOT_PACKAGE + "." + module + "..")
                    .toArray(String[]::new);

            ArchRule rule = noClasses()
                    .that()
                    .resideInAnyPackage(otherModules)
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(
                            ROOT_PACKAGE + "." + targetModule + ".domain..",
                            ROOT_PACKAGE + "." + targetModule + ".adapter..",
                            ROOT_PACKAGE + "." + targetModule + ".config..")
                    .allowEmptyShould(true)
                    .as("Modules do not access " + targetModule
                            + " Domain, Adapter, or configuration internals");

            rule.check(PRODUCTION_CLASSES);
        }
    }

    @Test
    void credentialPublicationHasNoProductionIssuerOrReflectionBypass() {
        noClasses()
                .should().callConstructor(
                        "com.enterprise.fashion.ecommerce.identity.application.credential.AcceptedCredentialPublication",
                        "java.util.UUID",
                        "com.enterprise.fashion.ecommerce.identity.domain.model.CredentialSubject",
                        "java.lang.String", "java.util.UUID")
                .as("No production code issues an accepted credential capability in this slice")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideInAPackage(ROOT_PACKAGE + ".identity..")
                .should().dependOnClassesThat().resideInAnyPackage("java.lang.reflect..", "sun.misc..")
                .as("Identity production code has no reflective capability-construction bypass")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void credentialSourceAccessStaysBehindItsApplicationBoundary() {
        noClasses().that().resideOutsideOfPackage(ROOT_PACKAGE + ".identity.config..")
                .should().callConstructor(
                        "com.enterprise.fashion.ecommerce.identity.application.credential.CredentialSource",
                        "com.enterprise.fashion.ecommerce.identity.application.port.out.CredentialSourcePort",
                        "org.springframework.transaction.support.TransactionOperations")
                .as("Only configuration wires the evidence producer to a trusted source")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackages(
                        ROOT_PACKAGE + ".identity.application.credential..",
                        ROOT_PACKAGE + ".identity.application.port.out..",
                        ROOT_PACKAGE + ".identity.adapter.out.credential.source..",
                        ROOT_PACKAGE + ".identity.config..")
                .should().dependOnClassesThat().haveFullyQualifiedName(
                        ROOT_PACKAGE + ".identity.application.port.out.CredentialSourcePort")
                .as("Ordinary application callers cannot bypass credential evidence production")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackages(
                        ROOT_PACKAGE + ".identity.adapter.out.credential.source..",
                        ROOT_PACKAGE + ".identity.config..")
                .should().dependOnClassesThat().resideInAPackage(
                        ROOT_PACKAGE + ".identity.adapter.out.credential.source..")
                .as("Credential persistence remains behind the Identity source Adapter")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void sourceBoundVerificationKeepsSecretsAndAuthorityInsideIdentity() {
        noClasses().that().resideOutsideOfPackages(
                        ROOT_PACKAGE + ".identity.application.credential..",
                        ROOT_PACKAGE + ".identity.application.port.out..",
                        ROOT_PACKAGE + ".identity.adapter.out.credential.source..")
                .should().dependOnClassesThat().haveFullyQualifiedName(
                        ROOT_PACKAGE + ".identity.application.credential.CredentialVerifierObservation")
                .as("Verifier-bearing observations stay inside the Identity source/verification boundary")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideInAPackage(ROOT_PACKAGE + ".identity.application.credential..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework.security..", "org.springframework.session..",
                        ROOT_PACKAGE + ".identity.adapter.out.session..")
                .as("Credential verification creates no security Principal or Session")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage(ROOT_PACKAGE + ".identity.config..")
                .should().callConstructor(
                        ROOT_PACKAGE + ".identity.application.credential.VerifySourceBoundCustomerPassword",
                        ROOT_PACKAGE + ".identity.application.credential.CredentialSource",
                        ROOT_PACKAGE + ".identity.application.port.out.CustomerPasswordVerificationPort")
                .as("Only configuration wires source-bound verification to trusted collaborators")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void dormantStaffOidcVerificationHasNoWebOrSecurityActivationPath() {
        noClasses().that().resideInAnyPackage(
                        ROOT_PACKAGE + ".identity.application.staff..",
                        ROOT_PACKAGE + ".identity.application.port.out..",
                        ROOT_PACKAGE + ".identity.adapter.out.staff..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework.web..", "org.springframework.security.oauth2..",
                        "org.springframework.security.web..", "org.springframework.session..")
                .as("dormant Staff OIDC verification cannot activate HTTP, OAuth2 or Sessions")
                .check(PRODUCTION_CLASSES);
        noClasses().should().callConstructor(
                        ROOT_PACKAGE + ".identity.application.staff.VerifiedStaffAuthentication",
                        ROOT_PACKAGE + ".identity.domain.model.StaffIdentityReference")
                .as("provider-neutral verification cannot issue verified Staff evidence")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage(ROOT_PACKAGE + ".identity.config..")
                .should().callConstructor(
                        ROOT_PACKAGE + ".identity.application.staff.VerifyStaffOidcAuthentication",
                        ROOT_PACKAGE + ".identity.application.staff.StaffOidcAuthorizationTransactions",
                        ROOT_PACKAGE + ".identity.application.port.out.StaffOidcAuthenticationVerifier")
                .as("only Identity configuration may compose the dormant verification boundary")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackages(
                        ROOT_PACKAGE + ".identity.application.staff..",
                        ROOT_PACKAGE + ".identity.application.port.out..",
                        ROOT_PACKAGE + ".identity.adapter.out.staff..",
                        ROOT_PACKAGE + ".identity.config..")
                .should().dependOnClassesThat().haveFullyQualifiedName(
                        ROOT_PACKAGE + ".identity.application.port.out.StaffOidcAuthenticationVerifier")
                .as("other production boundaries cannot bypass V16-owned Staff OIDC orchestration")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage(ROOT_PACKAGE + ".identity.adapter.out.staff..")
                .should().dependOnClassesThat().haveSimpleNameStartingWith("StaffOidcIdToken")
                .orShould().dependOnClassesThat().haveSimpleName("StaffOidcTokenTrust")
                .orShould().dependOnClassesThat().haveSimpleNameStartingWith("StaffOidcTokenResponse")
                .orShould().dependOnClassesThat().haveSimpleName("StaffOidcProviderRegistration")
                .orShould().dependOnClassesThat().haveSimpleName("StaffOidcProviderRegistrationResolver")
                .as("dormant token validation types remain confined to the Identity Staff adapter")
                .check(PRODUCTION_CLASSES);
        noClasses().that().haveSimpleNameStartingWith("StaffOidcProviderRegistration")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "java.net.http..", "org.springframework.web..", "org.springframework.security..",
                        "org.springframework.session..", "org.springframework.core.env..",
                        "org.springframework.boot.context.properties..")
                .as("dormant provider registration cannot perform HTTP or activate security and Sessions")
                .check(PRODUCTION_CLASSES);
        noClasses().that().haveSimpleName("StaffOidcProviderRegistrationResolver")
                .should().dependOnClassesThat().haveSimpleName("VerifiedStaffAuthentication")
                .as("registration resolution cannot issue positive Staff authentication evidence")
                .check(PRODUCTION_CLASSES);
        noClasses().that().haveSimpleName("StaffOidcRegistrationTokenVerifier")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "java.net.http..", "org.springframework.web..", "org.springframework.security..",
                        "org.springframework.session..", "org.springframework.core.env..",
                        "org.springframework.boot.context.properties..")
                .as("dormant registration-token binding cannot perform HTTP or activate security and Sessions")
                .check(PRODUCTION_CLASSES);
        noClasses().that().haveSimpleName("StaffOidcRegistrationTokenVerifier")
                .should().dependOnClassesThat().haveFullyQualifiedName(
                        ROOT_PACKAGE + ".identity.application.staff.VerifiedStaffAuthentication")
                .orShould().dependOnClassesThat().haveFullyQualifiedName(
                        ROOT_PACKAGE + ".identity.application.port.out.StaffOidcAuthenticationVerifier")
                .as("registration-token binding cannot issue Staff evidence or become an operational verifier")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage(ROOT_PACKAGE + ".identity.adapter.out.staff..")
                .should().dependOnClassesThat().haveSimpleName("StaffOidcRegistrationTokenVerifier")
                .as("dormant registration-token binding remains confined to the Identity Staff adapter")
                .check(PRODUCTION_CLASSES);
        noClasses().that().haveSimpleName("StaffOidcAuthorizationCodeExchangePreparer")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "java.net.http..", "org.springframework.web..", "org.springframework.security..",
                        "org.springframework.session..", "org.springframework.core.env..",
                        "org.springframework.boot.context.properties..",
                        ROOT_PACKAGE + ".identity.application.credential..",
                        ROOT_PACKAGE + ".identity.adapter.out.credential..")
                .as("dormant exchange preparation cannot perform HTTP, activate security, or load credentials")
                .check(PRODUCTION_CLASSES);
        noClasses().that().haveSimpleName("StaffOidcAuthorizationCodeExchangePreparer")
                .should().dependOnClassesThat().haveFullyQualifiedName(
                        ROOT_PACKAGE + ".identity.application.staff.VerifiedStaffAuthentication")
                .orShould().dependOnClassesThat().haveFullyQualifiedName(
                        ROOT_PACKAGE + ".identity.application.port.out.StaffOidcAuthenticationVerifier")
                .as("exchange preparation cannot issue Staff evidence or become an operational verifier")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage(ROOT_PACKAGE + ".identity.adapter.out.staff..")
                .should().dependOnClassesThat().haveSimpleName("StaffOidcAuthorizationCodeExchangePreparer")
                .as("dormant exchange preparation remains confined to the Identity Staff adapter")
                .check(PRODUCTION_CLASSES);
        noClasses().that().haveSimpleName("StaffOidcExchangePreparationVerifier")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "java.net.http..", "org.springframework.web..",
                        "org.springframework.security.oauth2..", "org.springframework.security.core..",
                        "org.springframework.security.web..", "org.springframework.session..",
                        "org.springframework.core.env..", "org.springframework.boot.context.properties..",
                        ROOT_PACKAGE + ".identity.application.credential..",
                        ROOT_PACKAGE + ".identity.adapter.out.credential..")
                .as("dormant exchange binding cannot perform HTTP, load credentials, or activate security")
                .check(PRODUCTION_CLASSES);
        noClasses().that().haveSimpleName("StaffOidcExchangePreparationVerifier")
                .should().dependOnClassesThat().haveFullyQualifiedName(
                        ROOT_PACKAGE + ".identity.application.staff.VerifiedStaffAuthentication")
                .orShould().dependOnClassesThat().haveFullyQualifiedName(
                        ROOT_PACKAGE + ".identity.application.staff.ResolveAuthenticatedStaff")
                .orShould().dependOnClassesThat().haveSimpleName("StaffOidcRegistrationTokenVerifier")
                .orShould().dependOnClassesThat().haveSimpleNameStartingWith("StaffOidcTokenResponse")
                .orShould().dependOnClassesThat().haveSimpleName("StaffOidcIdTokenValidator")
                .as("dormant exchange binding cannot issue Staff evidence, resolve associations, or validate tokens")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideOutsideOfPackage(ROOT_PACKAGE + ".identity.adapter.out.staff..")
                .should().dependOnClassesThat().haveSimpleName("StaffOidcExchangePreparationVerifier")
                .as("dormant exchange binding remains confined to the Identity Staff adapter")
                .check(PRODUCTION_CLASSES);
        noClasses().that().resideInAnyPackage(
                        ROOT_PACKAGE + ".identity.adapter.in..", ROOT_PACKAGE + ".identity.config..")
                .should().dependOnClassesThat().haveSimpleName("StaffOidcExchangePreparationVerifier")
                .as("dormant exchange binding has no web entry point or operational Spring wiring")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void productEvidenceStorageCannotBecomeAnApplicationAcceptanceWriter() {
        noClasses().that().resideOutsideOfPackage(ROOT_PACKAGE + ".product.adapter.out.evidence..")
                .should().dependOnClassesThat().resideInAPackage(ROOT_PACKAGE + ".product.adapter.out.evidence..")
                .as("Product evidence storage remains behind a read-only application Port")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void sharedCodeDoesNotDependOnBusinessModuleInternals() {
        String[] businessModuleInternals = BUSINESS_MODULE_SEGMENTS.stream()
                .flatMap(module -> Stream.of(
                        ROOT_PACKAGE + "." + module + ".domain..",
                        ROOT_PACKAGE + "." + module + ".adapter..",
                        ROOT_PACKAGE + "." + module + ".config.."))
                .toArray(String[]::new);

        noClasses()
                .that()
                .resideInAPackage(SHARED_PACKAGE + "..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(businessModuleInternals)
                .allowEmptyShould(true)
                .as("shared technical code does not access business Module internals")
                .check(PRODUCTION_CLASSES);
    }
}
