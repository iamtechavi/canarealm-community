// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackages;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.app.alert.MailNotifier;
import com.canarealm.app.alert.OutboxSender;
import com.canarealm.app.config.KeycloakProperties;
import com.canarealm.app.edition.EditionAutoConfiguration;
import com.canarealm.app.http.JdkOutboundHttp;
import com.canarealm.app.keycloak.ClientCredentialsLogin;
import com.canarealm.app.keycloak.RestKeycloakAdminApi;
import com.canarealm.app.probe.HealthProbe;
import com.canarealm.app.storage.JdbcAnalysisStore;
import com.canarealm.app.storage.JdbcCanaryStore;
import com.canarealm.app.storage.JdbcSnapshotStore;
import com.canarealm.app.storage.JdbcUiQueries;
import com.canarealm.app.web.ProStatus;
import com.canarealm.app.web.problems.ProblemsController;
import com.canarealm.app.web.security.WebSecurityConfiguration;
import com.canarealm.core.CanarealmVersion;
import com.canarealm.core.alert.Notifier;
import com.canarealm.core.analysis.ChangeAnalyzer;
import com.canarealm.core.canary.CanaryStore;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.diff.CanonicalDiff;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.rules.ScopeMappingRule;
import com.canarealm.core.snapshot.RealmCollector;
import com.canarealm.core.snapshot.SnapshotRecorder;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.core.importer.Location;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.http.HttpRequest;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.client.RestClient;

class ArchitectureTest {

    private static final String CORE = "com.canarealm.core..";
    private static final String APP = "com.canarealm.app..";
    private static final String[] ALLOWED_FOR_THE_APP = {"java..", "javax..", "jakarta..", "org.springframework..",
            "org.slf4j..", "tools.jackson..", "com.fasterxml.jackson.annotation..", "com.github.difflib..", CORE, APP};

    static final ImportOption NO_TEST_FIXTURES = (Location location) -> !location.contains("/testFixtures/")
            && !location.contains("-test-fixtures");

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .withImportOption(NO_TEST_FIXTURES)
            .importPackages("com.canarealm");

    @Test
    void importsTheProductionClassesOfTheCoreAndTheApplicationOnly() {
        assertThat(CLASSES.that(resideInAPackage(CORE))).isNotEmpty();
        assertThat(CLASSES.that(resideInAPackage(APP))).isNotEmpty();
        assertThat(CLASSES.that(resideOutsideOfPackages(CORE, APP)))
                .as("the application tests see no extension module").isEmpty();
        assertThat(CLASSES.contain(CanarealmVersion.class)).isTrue();
        assertThat(CLASSES.contain(KeycloakTarget.class)).isTrue();
        assertThat(CLASSES.contain(RealmCollector.class)).isTrue();
        assertThat(CLASSES.contain(SnapshotRecorder.class)).isTrue();
        assertThat(CLASSES.contain(KeycloakProperties.class)).isTrue();
        assertThat(CLASSES.contain(RestKeycloakAdminApi.class)).isTrue();
        assertThat(CLASSES.contain(JdbcSnapshotStore.class)).isTrue();
        assertThat(CLASSES.contain(CanonicalDiff.class)).isTrue();
        assertThat(CLASSES.contain(ScopeMappingRule.class)).isTrue();
        assertThat(CLASSES.contain(ChangeAnalyzer.class)).isTrue();
        assertThat(CLASSES.contain(JdbcAnalysisStore.class)).isTrue();
        assertThat(CLASSES.contain(MailNotifier.class)).isTrue();
        assertThat(CLASSES.contain(OutboxSender.class)).isTrue();
        assertThat(CLASSES.contain(Notifier.class)).isTrue();
        assertThat(CLASSES.contain(CanaryStore.class)).isTrue();
        assertThat(CLASSES.contain(JdbcCanaryStore.class)).isTrue();
        assertThat(CLASSES.contain(JdbcUiQueries.class)).isTrue();
        assertThat(CLASSES.contain(WebSecurityConfiguration.class)).isTrue();
        assertThat(CLASSES.contain(ProblemsController.class)).isTrue();
        assertThat(CLASSES.contain(ProStatus.class)).isTrue();
        assertThat(CLASSES.contain(EditionAutoConfiguration.class)).isTrue();
        assertThat(CLASSES.contain(HealthProbe.class)).isTrue();
        assertThat(CLASSES.contain(ArchitectureTest.class)).as("test classes are excluded").isFalse();
        assertThat(CLASSES.contain("com.canarealm.app.storage.H2TestDatabase")).as("test fixtures are excluded")
                .isFalse();
    }

    @Test
    void coreDoesNotDependOnSpring() {
        noClasses().that().resideInAPackage(CORE)
                .should().dependOnClassesThat().resideInAPackage("org.springframework..")
                .because("canarealm-core is a plain Java library")
                .check(CLASSES);
    }

    @Test
    void coreUsesOnlyTheJdkAndJackson() {
        classes().that().resideInAPackage(CORE)
                .should().onlyDependOnClassesThat().resideInAnyPackage(
                        "java..", "tools.jackson..", "com.fasterxml.jackson.annotation..", CORE)
                .because("canarealm-core is a plain Java library whose only dependency is Jackson 3")
                .check(CLASSES);
    }

    @Test
    void coreDoesNotDependOnTheApplication() {
        noClasses().that().resideInAPackage(CORE)
                .should().dependOnClassesThat().resideInAPackage(APP)
                .because("only canarealm-app assembles the modules")
                .check(CLASSES);
    }

    @Test
    void theApplicationUsesOnlyItsLibrariesTheCoreAndItself() {
        classes().that().resideInAPackage(APP)
                .should().onlyDependOnClassesThat().resideInAnyPackage(ALLOWED_FOR_THE_APP)
                .because("extension modules plug into the application through its own types; the application never"
                        + " names them")
                .check(CLASSES);
    }

    @Test
    void theEditionDefaultsAreAnAutoConfigurationOutsideTheComponentScan() {
        assertThat(CLASSES.get(EditionAutoConfiguration.class.getName()).isAnnotatedWith(AutoConfiguration.class))
                .isTrue();
        classes().that().resideInAPackage("com.canarealm.app.edition..")
                .should().onlyBeAccessed().byClassesThat().resideInAPackage("com.canarealm.app.edition..")
                .because("the edition defaults are found through the auto-configuration imports, not by other classes")
                .check(CLASSES);
    }

    @Test
    void onlyTheAlertPackageSendsMail() {
        noClasses().that().resideOutsideOfPackage("com.canarealm.app.alert..")
                .should().dependOnClassesThat().resideInAnyPackage("org.springframework.mail..", "jakarta.mail..")
                .because("mail is one adapter of the alert outbox and must not leak into checks, storage or the core")
                .check(CLASSES);
    }

    @Test
    void theStorageDoesNotKnowTheAlertChannels() {
        noClasses().that().resideInAPackage("com.canarealm.app.storage..")
                .should().dependOnClassesThat().resideInAnyPackage("com.canarealm.app.alert..")
                .check(CLASSES);
    }

    @Test
    void theStorageDoesNotKnowTheWebInterface() {
        noClasses().that().resideInAPackage("com.canarealm.app.storage..")
                .should().dependOnClassesThat().resideInAPackage("com.canarealm.app.web..")
                .because("storage returns plain records; pages turn them into text")
                .check(CLASSES);
    }

    @Test
    void theWebInterfaceDoesNotKnowTheEditionDefaults() {
        noClasses().that().resideInAPackage("com.canarealm.app.web..")
                .should().dependOnClassesThat().resideInAPackage("com.canarealm.app.edition..")
                .because("pages read the edition only through beans of app.web types")
                .check(CLASSES);
    }

    @Test
    void onlyTheWebInterfaceUsesSpringSecurity() {
        noClasses().that().resideOutsideOfPackage("com.canarealm.app.web..")
                .should().dependOnClassesThat().resideInAPackage("org.springframework.security..")
                .because("sign-in belongs to the web interface; checks, storage and alerts must not depend on it")
                .check(CLASSES);
    }

    @Test
    void theHealthProbeUsesOnlyTheJdkBase() {
        classes().that().resideInAPackage("com.canarealm.app.probe..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("java.lang..", "java.io..", "java.net..",
                        "java.nio..", "java.util..", "com.canarealm.app.probe..")
                .because("the container health check starts it with a tiny JVM and only /app/classes on the class path")
                .check(CLASSES);
    }

    @Test
    void theApplicationNeverWritesToKeycloak() {
        noClasses().that().resideInAPackage(APP)
                .should().callMethod(RestClient.class, "put")
                .orShould().callMethod(RestClient.class, "patch")
                .orShould().callMethod(RestClient.class, "delete")
                .orShould().callMethod(RestClient.class, "method", HttpMethod.class)
                .because("the free edition only reads Keycloak; writing belongs to the optional Undo of an extension"
                        + " module, with its own account")
                .check(CLASSES);
        noClasses().that().resideInAPackage(APP)
                .and().doNotHaveFullyQualifiedName(ClientCredentialsLogin.class.getName())
                .should().callMethod(RestClient.class, "post")
                .because("the only POST of the free edition is the client_credentials token request")
                .check(CLASSES);
        assertThat(KeycloakAdminApi.class.getDeclaredMethods()).extracting(Method::getName)
                .containsExactly("get");
    }

    @Test
    void theApplicationSendsNoOtherWritingRequestThroughAnyHttpClient() {
        noClasses().that().resideInAPackage(APP)
                .should().callMethod(HttpRequest.Builder.class, "PUT", HttpRequest.BodyPublisher.class)
                .orShould().callMethod(HttpRequest.Builder.class, "DELETE")
                .orShould().callMethod(HttpRequest.Builder.class, "method", String.class, HttpRequest.BodyPublisher.class)
                .orShould().callMethod(HttpURLConnection.class, "setRequestMethod", String.class)
                .orShould().dependOnClassesThat().haveFullyQualifiedName("org.springframework.web.client.RestTemplate")
                .orShould().dependOnClassesThat()
                .haveFullyQualifiedName("org.springframework.web.reactive.function.client.WebClient")
                .because("the free edition only reads Keycloak, and its other HTTP client only posts alert webhooks")
                .check(CLASSES);
        noClasses().that().resideInAPackage(APP).and().doNotHaveFullyQualifiedName(JdkOutboundHttp.class.getName())
                .should().callMethod(HttpRequest.Builder.class, "POST", HttpRequest.BodyPublisher.class)
                .because("the only other POST of the free edition is the JSON webhook of the alert channels")
                .check(CLASSES);
    }

    @Test
    void controllersLiveOnlyInTheWebInterface() {
        noClasses().that().resideOutsideOfPackage("com.canarealm.app.web..")
                .should().beMetaAnnotatedWith(Controller.class)
                .orShould().beMetaAnnotatedWith(ControllerAdvice.class)
                .because("every page is served by app.web, behind its security rules")
                .check(CLASSES);
    }

    @Test
    void packagesHaveNoCycles() {
        slices().matching("com.canarealm.(*).(*)..").should().beFreeOfCycles().check(CLASSES);
    }

    @Test
    void theRulesDetectARealDependency() {
        assertThatThrownBy(() -> noClasses().that().resideInAPackage(APP)
                        .should().dependOnClassesThat().resideInAPackage(CORE)
                        .check(CLASSES))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(KeycloakTarget.class.getName());
        assertThatThrownBy(() -> classes().that().resideInAPackage(APP)
                        .should().onlyDependOnClassesThat().resideInAnyPackage("java..", APP)
                        .check(CLASSES))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("org.springframework");
        String withoutDiffLibrary = Arrays.stream(ALLOWED_FOR_THE_APP).filter(name -> !name.startsWith("com.github"))
                .collect(Collectors.joining(","));
        assertThatThrownBy(() -> classes().that().resideInAPackage(APP)
                        .should().onlyDependOnClassesThat().resideInAnyPackage(withoutDiffLibrary.split(","))
                        .check(CLASSES))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("com.github.difflib");
        assertThatThrownBy(() -> noClasses().that().resideInAPackage("com.canarealm.app.edition..")
                        .should().dependOnClassesThat().resideInAPackage("com.canarealm.app.web..")
                        .check(CLASSES))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(ProStatus.class.getName());
        assertThatThrownBy(() -> noClasses().that().resideInAPackage("com.canarealm.app.web..")
                        .should().dependOnClassesThat().resideInAPackage("org.springframework.security..")
                        .check(CLASSES))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(WebSecurityConfiguration.class.getName());
        assertThatThrownBy(() -> noClasses().should().beMetaAnnotatedWith(Controller.class).check(CLASSES))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(ProblemsController.class.getName());
    }
}
