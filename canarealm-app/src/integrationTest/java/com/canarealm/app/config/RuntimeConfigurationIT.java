// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.canarealm.app.CanarealmApplication;
import com.canarealm.app.alert.AlertChannels;
import com.canarealm.app.alert.AlertProperties;
import com.canarealm.app.alert.InvalidAlertConfigurationException;
import com.canarealm.app.alert.OutboxSender;
import com.canarealm.app.check.AfterCheck;
import com.canarealm.app.check.CheckRunner;
import com.canarealm.app.check.CheckScheduling;
import com.canarealm.app.check.ExtraRules;
import com.canarealm.app.check.FirstRealm;
import com.canarealm.app.check.FirstRealmChecks;
import com.canarealm.app.check.RealmChecks;
import com.canarealm.app.check.RealmWatch;
import com.canarealm.app.check.WatchedRealms;
import com.canarealm.app.check.RiskRules;
import com.canarealm.app.keycloak.ReaderTokenProvider;
import com.canarealm.app.web.ProStatus;
import com.canarealm.app.web.ProStatusSource;
import com.canarealm.app.web.realms.RealmOverviewSource;
import com.canarealm.app.web.security.AdminAccount;
import com.canarealm.app.web.security.InvalidUiConfigurationException;
import com.canarealm.app.web.security.SignInMethod;
import com.canarealm.core.alert.Notifier;
import com.canarealm.core.analysis.ChangeAnalyzer;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.snapshot.RealmCollector;
import com.canarealm.core.snapshot.SnapshotRecorder;
import com.canarealm.core.snapshot.SnapshotStore;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.validation.FieldError;

@ExtendWith(OutputCaptureExtension.class)
class RuntimeConfigurationIT {

    private static final Map<String, Object> COMPLETE = Map.of(
            "CANAREALM_KEYCLOAK_URL", "https://sso.example.com",
            "CANAREALM_KEYCLOAK_REALM", "customers",
            "CANAREALM_KEYCLOAK_READER_CLIENTSECRET", "reader-secret");

    private static ConfigurableApplicationContext start(Map<String, Object> environmentVariables) {
        Map<String, Object> variables = new HashMap<>(environmentVariables);
        variables.putIfAbsent("CANAREALM_SCHEDULER_ENABLED", "false");
        if (!variables.containsKey("CANAREALM_DATADIR") && !variables.containsKey("CANAREALM_DATA_DIR")) {
            variables.putIfAbsent("SPRING_DATASOURCE_URL", "jdbc:h2:mem:runtime-" + UUID.randomUUID()
                    + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1");
        }
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        SpringApplication application = new SpringApplication(CanarealmApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setEnvironment(environment);
        return application.run();
    }

    private static ConfigurableApplicationContext startWeb(Map<String, Object> environmentVariables) {
        Map<String, Object> variables = new HashMap<>(environmentVariables);
        variables.putIfAbsent("CANAREALM_SCHEDULER_ENABLED", "false");
        variables.putIfAbsent("SERVER_PORT", "0");
        variables.putIfAbsent("SPRING_DATASOURCE_URL", "jdbc:h2:mem:runtime-web-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1");
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        SpringApplication application = new SpringApplication(CanarealmApplication.class);
        application.setWebApplicationType(WebApplicationType.SERVLET);
        application.setEnvironment(environment);
        return application.run();
    }

    private static Map<String, Object> completeWith(String name, String value) {
        Map<String, Object> env = new HashMap<>(COMPLETE);
        env.put(name, value);
        return env;
    }

    @Test
    void environmentVariablesOverrideTheProfileFiles() {
        Map<String, Object> env = Map.of(
                "SPRING_PROFILES_ACTIVE", "local",
                "CANAREALM_KEYCLOAK_REALM", "other",
                "CANAREALM_KEYCLOAK_URL", "https://sso.example.com/",
                "CANAREALM_KEYCLOAK_CANARY_CLIENTID", "canary-from-env",
                "CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET", "canary-secret-from-env",
                "CANAREALM_KEYCLOAK_CHECKINTERVAL", "30s");

        try (ConfigurableApplicationContext context = start(env)) {
            KeycloakTarget target = context.getBean(KeycloakTarget.class);

            assertThat(target.realm()).isEqualTo("other");
            assertThat(target.url()).isEqualTo(URI.create("https://sso.example.com"));
            assertThat(target.canary().clientId()).isEqualTo("canary-from-env");
            assertThat(target.canary().clientSecret()).isEqualTo("canary-secret-from-env");
            assertThat(target.checkInterval()).isEqualTo(Duration.ofSeconds(30));
            assertThat(target.reader().clientId()).isEqualTo("canarealm-reader");
            assertThat(target.reader().clientSecret()).isNotBlank();
        }
    }

    @Test
    void theLabFileIsLoadedFromTheLabFolderWithTheLocalProfile() {
        String folder = System.getProperty("canarealm.lab-config-dir");
        assertThat(folder).as("system property canarealm.lab-config-dir").isNotBlank();
        assertThat(Path.of(folder).resolve("application-local.yml")).isRegularFile();
        Map<String, Object> env = Map.of(
                "SPRING_PROFILES_ACTIVE", "local",
                "SPRING_CONFIG_ADDITIONAL_LOCATION", "file:" + folder + "/");

        try (ConfigurableApplicationContext context = start(env)) {
            KeycloakTarget target = context.getBean(KeycloakTarget.class);
            List<String> sources = context.getEnvironment().getPropertySources().stream()
                    .map(source -> source.getName()).toList();

            assertThat(target.realm()).isEqualTo("shop");
            assertThat(target.url()).isEqualTo(URI.create("http://localhost:8180"));
            assertThat(sources).anySatisfy(name -> assertThat(name).startsWith("Config resource 'file [")
                    .contains("application-local.yml"));
        }
    }

    @Test
    void aCompleteConfigurationFromEnvironmentVariablesAloneIsEnough() {
        try (ConfigurableApplicationContext context = start(COMPLETE)) {
            KeycloakTarget target = context.getBean(KeycloakTarget.class);

            assertThat(target.realm()).isEqualTo("customers");
            assertThat(target.reader().clientId()).isEqualTo("canarealm-reader");
            assertThat(target.canary().clientId()).isEqualTo("canarealm-canary");
            assertThat(target.checkInterval()).isEqualTo(Duration.ofMinutes(5));
        }
    }

    @Test
    void theCanaryClientSecretIsOptional(CapturedOutput output) {
        Map<String, Object> blankLines = completeWith("CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET", "");
        blankLines.put("CANAREALM_KEYCLOAK_CANARY_CLIENTID", "");
        List<Map<String, Object>> withoutSecret = List.of(COMPLETE,
                completeWith("CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET", ""),
                completeWith("CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET", "  "),
                blankLines,
                completeWith("CANAREALM_CANARY_ENABLED", "true"));
        for (Map<String, Object> env : withoutSecret) {
            try (ConfigurableApplicationContext context = start(env)) {
                KeycloakTarget target = context.getBean(KeycloakTarget.class);

                assertThat(target.canary().clientId()).isEqualTo("canarealm-canary");
                assertThat(target.canary().hasSecret()).isFalse();
                assertThat(target.canary().clientSecret()).isEmpty();
                assertThat(context.getBean(ProStatusSource.class).current().installed()).isFalse();
            }
        }

        assertThat(output).contains("configured for realm 'customers' at https://sso.example.com (reader client"
                + " 'canarealm-reader', check interval PT5M)").doesNotContain("canary client '")
                .doesNotContain("APPLICATION FAILED TO START");

        try (ConfigurableApplicationContext context = start(completeWith("CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET",
                "canary-secret"))) {
            assertThat(context.getBean(KeycloakTarget.class).canary().hasSecret()).isTrue();
            assertThat(output).contains("(reader client 'canarealm-reader', canary client 'canarealm-canary', check"
                    + " interval PT5M)").doesNotContain("canary-secret");
        }
    }

    @Test
    void aCanaryClientSecretWithSurroundingWhitespaceIsRejectedWithoutPrintingIt(CapturedOutput output) {
        Throwable failure = catchThrowable(() -> start(completeWith("CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET",
                " canary-secret-value")).close());

        assertThat(findCause(failure, InvalidKeycloakConfigurationException.class))
                .hasMessage("clientSecret of client 'canarealm-canary' must not start or end with whitespace");
        assertThat(output).contains("APPLICATION FAILED TO START").doesNotContain("canary-secret-value");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANAREALM_DATADIR", "CANAREALM_DATA_DIR"})
    void theDatabaseFileIsCreatedInTheConfiguredDataDirectory(String variable, @TempDir Path dataDir) {
        try (ConfigurableApplicationContext context = start(completeWith(variable, dataDir.toString()))) {
            assertThat(context.getEnvironment().getProperty("canarealm.data-dir")).isEqualTo(dataDir.toString());
            assertThat(context.getBean(SnapshotStore.class).latestSnapshot(1)).isEmpty();
            assertThat(context.getBeansOfType(CheckScheduling.class)).isEmpty();
        }

        assertThat(dataDir.resolve("canarealm.mv.db")).isRegularFile();
    }

    @Test
    void aPlainRelativeDataDirectoryIsResolvedAgainstTheWorkingDirectory() throws IOException {
        String relative = "build/relative-data-" + UUID.randomUUID();
        Path absolute = Path.of(relative).toAbsolutePath();
        try {
            try (ConfigurableApplicationContext context = start(completeWith("CANAREALM_DATA_DIR", relative))) {
                assertThat(context.getEnvironment().getProperty("canarealm.data-dir")).isEqualTo(absolute.toString());
                assertThat(context.getBean(SnapshotStore.class).latestSnapshot(1)).isEmpty();
            }

            assertThat(absolute.resolve("canarealm.mv.db")).isRegularFile();
        } finally {
            try (Stream<Path> files = Files.walk(absolute)) {
                files.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }

    @Test
    void theSchedulerIsOnByDefaultAndUsesTheCheckInterval(CapturedOutput output) {
        Map<String, Object> env = completeWith("CANAREALM_SCHEDULER_ENABLED", "true");
        env.put("CANAREALM_SCHEDULER_INITIALDELAY", "1h");
        env.put("CANAREALM_KEYCLOAK_CHECKINTERVAL", "15s");

        try (ConfigurableApplicationContext context = start(env)) {
            assertThat(context.getBeansOfType(CheckScheduling.class)).hasSize(1);
            assertThat(output).contains("Checks of realm 'customers' run every PT15S, the first one PT1H after startup");
            assertThat(context.containsBean("alertConfiguration.AlertScheduling")).isFalse();
        }
    }

    @Test
    void withoutAProModuleMoreRealmsAreNamedButOnlyTheFirstOneIsWatched(CapturedOutput output) {
        Map<String, Object> env = completeWith("CANAREALM_KEYCLOAK_REALMS", "partners,hr");
        env.put("CANAREALM_KEYCLOAK_ALLREALMS", "true");
        env.put("CANAREALM_SCHEDULER_ENABLED", "true");
        env.put("CANAREALM_SCHEDULER_INITIALDELAY", "1h");

        try (ConfigurableApplicationContext context = start(env)) {
            WatchedRealms realms = context.getBean(WatchedRealms.class);
            assertThat(realms).isInstanceOf(FirstRealm.class);
            assertThat(realms.watched()).containsExactly("customers");
            assertThat(realms.multi()).isFalse();
            assertThat(realms.watch("partners")).isEmpty();
            assertThat(realms.refusal()).contains("this build has no Pro module, so it watches one realm");
            assertThat(context.getBean(KeycloakTarget.class).realm()).isEqualTo("customers");
            assertThat(context.getBean(RealmChecks.class)).isInstanceOf(FirstRealmChecks.class);
            for (Class<?> part : List.of(KeycloakTarget.class, RealmWatch.class, CheckRunner.class, SnapshotRecorder.class,
                    RealmCollector.class, ChangeAnalyzer.class, KeycloakAdminApi.class, ReaderTokenProvider.class)) {
                assertThat(context.getBeansOfType(part)).as(part.getSimpleName()).hasSize(1);
            }
            assertThat(context.getBeansOfType(RealmOverviewSource.class)).isEmpty();
        }
        assertThat(output).containsOnlyOnce("More realms are configured (canarealm.keycloak.realms: partners, hr) and"
                + " canarealm.keycloak.all-realms is true, but this build has no Pro module, so it watches one realm;"
                + " Canarealm watches only realm 'customers'. The history of the other realms is kept")
                .contains("configured for realm 'customers' at https://sso.example.com (reader client")
                .contains("; also configured: 'partners', 'hr', not watched: this build has no Pro module, so it watches"
                        + " one realm)")
                .doesNotContain("configured for all realms")
                .contains("Checks of realm 'customers' run every PT5M, the first one PT1H after startup");
    }

    @Test
    void theRealmListAloneNamesTheFirstRealm() {
        Map<String, Object> env = new HashMap<>(COMPLETE);
        env.remove("CANAREALM_KEYCLOAK_REALM");
        env.put("CANAREALM_KEYCLOAK_REALMS", "partners,hr");

        try (ConfigurableApplicationContext context = start(env)) {
            assertThat(context.getBean(KeycloakTarget.class).realm()).isEqualTo("partners");
            assertThat(context.getBean(WatchedRealms.class).watched()).containsExactly("partners");
        }
    }

    @Test
    void mailAlertsAreOffUnlessTheyAreSwitchedOn() {
        try (ConfigurableApplicationContext context = start(COMPLETE)) {
            assertThat(context.getBean(AlertProperties.class).mail().enabled()).isFalse();
            assertThat(context.getBeansOfType(OutboxSender.class)).isEmpty();
        }
    }

    @Test
    void mailAlertsAreConfiguredWithEnvironmentVariables(CapturedOutput output) {
        Map<String, Object> env = completeWith("CANAREALM_ALERTS_MAIL_ENABLED", "true");
        env.put("CANAREALM_ALERTS_MAIL_FROM", "canarealm@example.com");
        env.put("CANAREALM_ALERTS_MAIL_TO", "secops@example.com,oncall@example.com");
        env.put("SPRING_MAIL_HOST", "smtp.example.com");
        env.put("SPRING_MAIL_PORT", "2525");
        env.put("CANAREALM_SCHEDULER_ENABLED", "true");
        env.put("CANAREALM_SCHEDULER_INITIALDELAY", "1h");
        env.put("CANAREALM_ALERTS_SENDER_INITIALDELAY", "1h");

        try (ConfigurableApplicationContext context = start(env)) {
            assertThat(context.containsBean("alertConfiguration.AlertScheduling")).isTrue();
            AlertProperties alerts = context.getBean(AlertProperties.class);
            assertThat(alerts.mail().to()).containsExactly("secops@example.com", "oncall@example.com");
            assertThat(context.getBean(OutboxSender.class)).isNotNull();
            assertThat(((JavaMailSenderImpl) context.getBean(JavaMailSender.class)).getPort()).isEqualTo(2525);
            assertThat(output).contains("Mail alerts are on: the outbox is sent every PT30S to 2 recipient(s)")
                    .doesNotContain("secops@example.com");
        }
    }

    @Test
    void mailAlertsWithoutAMailServerRefuseToStart(CapturedOutput output) {
        Map<String, Object> env = completeWith("CANAREALM_ALERTS_MAIL_ENABLED", "true");
        env.put("CANAREALM_ALERTS_MAIL_FROM", "canarealm@example.com");
        env.put("CANAREALM_ALERTS_MAIL_TO", "secops@example.com");

        assertThat(findCause(catchThrowable(() -> start(env).close()), InvalidAlertConfigurationException.class))
                .hasMessageContaining("spring.mail.host is not set");
        assertThat(output).contains("APPLICATION FAILED TO START")
                .contains("Invalid alert configuration (canarealm.alerts): canarealm.alerts.mail.enabled is true, but no"
                        + " mail server is configured (spring.mail.host is not set)")
                .contains("SPRING_MAIL_HOST")
                .doesNotContain("\tat ");
    }

    @Test
    void anInvalidRecipientIsReportedAtStartup(CapturedOutput output) {
        Map<String, Object> env = completeWith("CANAREALM_ALERTS_MAIL_ENABLED", "true");
        env.put("CANAREALM_ALERTS_MAIL_FROM", "canarealm@example.com");
        env.put("CANAREALM_ALERTS_MAIL_TO", "not an address");
        env.put("SPRING_MAIL_HOST", "smtp.example.com");

        assertThat(catchThrowable(() -> start(env).close())).isNotNull();
        assertThat(output).contains("APPLICATION FAILED TO START").contains("canarealm.alerts.mail.to contains an invalid"
                + " e-mail address");
    }

    @Test
    void anUnconfiguredInstallationRefusesToStartAndNamesTheMissingProperties() {
        Throwable failure = catchThrowable(() -> start(Map.of()).close());

        BindValidationException validation = findCause(failure, BindValidationException.class);
        assertThat(validation.getValidationErrors().getAllErrors())
                .map(error -> ((FieldError) error).getField())
                .containsExactlyInAnyOrder("url", "realm", "reader.clientSecret");
    }

    @Test
    void anInvalidValueIsReportedWithoutAStackTrace(CapturedOutput output) {
        Throwable failure = catchThrowable(() -> start(completeWith("CANAREALM_KEYCLOAK_CHECKINTERVAL", "5s")).close());

        assertThat(findCause(failure, InvalidKeycloakConfigurationException.class))
                .hasMessage("checkInterval must be at least PT10S, but was PT5S");
        assertThat(output)
                .contains("APPLICATION FAILED TO START")
                .contains("Invalid Keycloak configuration (canarealm.keycloak): checkInterval must be at least PT10S, but was PT5S")
                .doesNotContain("Application run failed")
                .doesNotContain("\tat ");
    }

    @Test
    void aUrlWithCredentialsIsRejectedWithoutPrintingThem(CapturedOutput output) {
        Throwable failure = catchThrowable(
                () -> start(completeWith("CANAREALM_KEYCLOAK_URL", "http://user:s3cr3t@my_keycloak:8080")).close());

        assertThat(findCause(failure, InvalidKeycloakConfigurationException.class))
                .hasMessage("url must not contain credentials (user info)");
        assertThat(output).contains("APPLICATION FAILED TO START").doesNotContain("s3cr3t");
    }

    private static final String BOT_TOKEN = "123456789:AAH-runtime-it-token-abcdefghijklmn";
    private static final String WEBHOOK = "https://hooks.slack.com/services/T0RUNTIME/B0RUNTIME/runtimeitsecret";

    @Test
    void withoutAProModuleOnlyTheFreeRulesRunAndProSwitchesAreNamedAsIgnored(CapturedOutput output) {
        Map<String, Object> env = new HashMap<>(COMPLETE);
        env.put("CANAREALM_SCHEDULER_ENABLED", "true");
        env.put("CANAREALM_SCHEDULER_INITIALDELAY", "1h");
        env.put("CANAREALM_ALERTS_TELEGRAM_ENABLED", "true");
        env.put("CANAREALM_ALERTS_TELEGRAM_BOTTOKEN", BOT_TOKEN);
        env.put("CANAREALM_ALERTS_SLACK_ENABLED", "true");
        env.put("CANAREALM_ALERTS_SLACK_WEBHOOKURL", WEBHOOK);
        env.put("CANAREALM_UI_OIDC_ENABLED", "true");
        env.put("CANAREALM_RULES_LIFETIMES_ACCESSTOKEN", "30s");

        try (ConfigurableApplicationContext context = start(env)) {
            ProStatus pro = context.getBean(ProStatusSource.class).current();
            assertThat(pro.installed()).isFalse();
            assertThat(pro.features()).isEmpty();
            assertThat(context.getBeansOfType(ExtraRules.class)).isEmpty();
            assertThat(context.getBeansOfType(AfterCheck.class)).isEmpty();
            assertThat(context.getBeansOfType(Notifier.class)).isEmpty();
            assertThat(context.getBeansOfType(OutboxSender.class)).isEmpty();
            assertThat(context.getBeansOfType(SignInMethod.class)).isEmpty();
            assertThat(context.getBean(AlertChannels.class).names()).isEmpty();
            assertThat(context.getBean(RiskRules.class).ids()).containsExactly("scope-mapping", "default-scope-removed",
                    "protocol-mapper");
            for (String name : context.getBeanDefinitionNames()) {
                Class<?> type = context.getType(name);
                String className = type == null ? "" : type.getName();
                assertThat(className).as(name).matches("^(|(?!com\\.canarealm\\.).*|com\\.canarealm\\.(app|core)\\..*)$");
            }
            assertThat(output).contains("Risk rules on: scope-mapping, default-scope-removed, protocol-mapper\n")
                    .contains("Canarealm Pro features are not part of this build: no Pro module is present")
                    .contains("canarealm.alerts.telegram.enabled is true, but this build has no Pro module")
                    .contains("canarealm.alerts.slack.enabled is true, but this build has no Pro module")
                    .contains("canarealm.ui.oidc.enabled is true, but this build has no Pro module")
                    .doesNotContain("Telegram alerts are on").doesNotContain("alerts are on")
                    .doesNotContain(BOT_TOKEN).doesNotContain("runtimeitsecret");
        }
    }

    @Test
    void keycloakSignInIsNotOfferedWithoutAProModuleAndThePasswordStillWorks(CapturedOutput output) {
        Map<String, Object> env = completeWith("CANAREALM_UI_OIDC_ENABLED", "true");
        env.put("CANAREALM_UI_ADMIN_PASSWORD", "{bcrypt}$2y$12$" + "a".repeat(53));
        env.put("CANAREALM_UI_OIDC_ISSUERURI", "https://sso.example.com");
        env.put("CANAREALM_UI_OIDC_CLIENTSECRET", "oidc-client-secret-value");

        try (ConfigurableApplicationContext context = startWeb(env)) {
            assertThat(context.getBean(AdminAccount.class).source()).isEqualTo(AdminAccount.PasswordSource.BCRYPT);
            assertThat(context.getBeansOfType(SignInMethod.class)).isEmpty();
            assertThat(output).contains("canarealm.ui.oidc.enabled is true, but this build has no Pro module")
                    .doesNotContain("Sign-in through Keycloak is on").doesNotContain("oidc-client-secret-value");
        }
    }

    @Test
    void aPlainAdministratorPasswordRefusesToStartWithoutPrintingIt(CapturedOutput output) {
        Map<String, Object> env = completeWith("CANAREALM_UI_ADMIN_PASSWORD", "plain-admin-password-value");

        assertThat(findCause(catchThrowable(() -> startWeb(env).close()), InvalidUiConfigurationException.class))
                .hasMessageContaining("must start with {bcrypt}");
        assertThat(output).contains("APPLICATION FAILED TO START")
                .contains("Invalid web interface configuration (canarealm.ui): canarealm.ui.admin.password must start"
                        + " with {bcrypt} (recommended) or {noop}")
                .contains("CANAREALM_UI_ADMIN_PASSWORD")
                .doesNotContain("plain-admin-password-value").doesNotContain("\tat ");
    }

    private static <T extends Throwable> T findCause(Throwable throwable, Class<T> type) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
        }
        throw new AssertionError("expected a " + type.getSimpleName() + " in the cause chain of " + throwable,
                throwable);
    }
}
