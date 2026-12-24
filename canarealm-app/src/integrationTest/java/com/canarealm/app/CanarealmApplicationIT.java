// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.alert.AlertProperties;
import com.canarealm.app.alert.OutboxSender;
import com.canarealm.app.check.CheckScheduling;
import com.canarealm.app.config.KeycloakProperties;
import com.canarealm.app.web.Browser;
import com.canarealm.core.CanarealmVersion;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.snapshot.SnapshotStore;
import java.lang.reflect.Field;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.boot.mail.health.MailHealthIndicator;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "canarealm.scheduler.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:application-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("local")
class CanarealmApplicationIT {

    private static final String LAB_PASSWORD = "canarealm-admin-lab-password";

    private static final ParameterizedTypeReference<Map<String, Object>> JSON_OBJECT =
            new ParameterizedTypeReference<>() {
            };

    @LocalServerPort
    private int port;

    @Autowired
    private KeycloakProperties properties;

    @Autowired
    private KeycloakTarget target;

    @Autowired
    private ApplicationContext context;

    private RestClient http;

    @BeforeEach
    void createClient() {
        http = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .defaultStatusHandler(status -> true, (request, response) -> {
                })
                .build();
    }

    @Test
    void bindsTheLocalLabProfile() {
        assertThat(properties.url()).isEqualTo(URI.create("http://localhost:8180"));
        assertThat(properties.realm()).isEqualTo("shop");
        assertThat(properties.reader().clientId()).isEqualTo("canarealm-reader");
        assertThat(properties.reader().clientSecret()).isNotBlank();
        assertThat(properties.canary().clientId()).isEqualTo("canarealm-canary");
        assertThat(properties.canary().clientSecret()).isNotBlank();
        assertThat(properties.checkInterval()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void exposesTheValidatedCoreRecord() {
        assertThat(target).isEqualTo(properties.toTarget());
        assertThat(target.realmUri()).isEqualTo(URI.create("http://localhost:8180/realms/shop"));
        assertThat(target.adminRealmUri()).isEqualTo(URI.create("http://localhost:8180/admin/realms/shop"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
    void isHealthyWithoutKeycloak(String path) {
        ResponseEntity<Map<String, Object>> response = http.get().uri(path).retrieve().toEntity(JSON_OBJECT);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("status", "UP");
    }

    @Test
    void healthDetailsAreHiddenFromAnonymousCallers() {
        ResponseEntity<Map<String, Object>> response =
                http.get().uri("/actuator/health").retrieve().toEntity(JSON_OBJECT);

        assertThat(response.getBody()).containsOnlyKeys("status", "groups");
    }

    @Test
    @SuppressWarnings("unchecked")
    void infoReportsTheBuildVersionAfterSigningIn() {
        Browser browser = new Browser("http://localhost:" + port);
        assertThat(browser.get("/actuator/info").statusCode()).isEqualTo(302);

        assertThat(Browser.location(browser.signIn("admin", LAB_PASSWORD))).endsWith("/");
        HttpResponse<String> info = browser.get("/actuator/info", Map.of("Accept", "application/json"));

        assertThat(info.statusCode()).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) JsonMapper.builder().build().readValue(info.body(), Map.class);
        assertThat((Map<String, Object>) body.get("build"))
                .containsEntry("version", CanarealmVersion.version())
                .containsEntry("artifact", "canarealm-app");
    }

    @Test
    void theSessionCookieIsHttpOnlyAndSameSiteLax() {
        HttpResponse<String> login = new Browser("http://localhost:" + port).get("/login");

        assertThat(login.headers().allValues("Set-Cookie")).anySatisfy(cookie -> assertThat(cookie)
                .startsWith("CANAREALM_SESSION=").contains("HttpOnly").contains("SameSite=Lax").doesNotContain("Secure"));
    }

    @Test
    void importsTheBuildInfoForTheBanner() {
        assertThat(context.getEnvironment().getProperty("build.version")).isEqualTo(CanarealmVersion.version());
        assertThat(context.getEnvironment().getProperty("spring.application.version")).isEqualTo(CanarealmVersion.version());
    }

    @Test
    void callsKeycloakWithTheJdkClientOverHttp11AndWithTimeouts() throws ReflectiveOperationException {
        ClientHttpRequestFactory factory = context.getBean(ClientHttpRequestFactory.class);
        HttpClientSettings settings = context.getBean(HttpClientSettings.class);

        assertThat(factory).isInstanceOf(JdkClientHttpRequestFactory.class);
        Field httpClient = JdkClientHttpRequestFactory.class.getDeclaredField("httpClient");
        httpClient.setAccessible(true);
        assertThat(((HttpClient) httpClient.get(factory)).version()).isEqualTo(HttpClient.Version.HTTP_1_1);
        assertThat(((HttpClient) httpClient.get(factory)).followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
        assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(settings.readTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(settings.redirects()).isEqualTo(HttpRedirects.DONT_FOLLOW);
    }

    @Test
    void schedulingCanBeSwitchedOff() {
        assertThat(context.getBeansOfType(CheckScheduling.class)).isEmpty();
        assertThat(context.getBean(SnapshotStore.class)).isNotNull();
        assertThat(context.containsBean("alertConfiguration.AlertScheduling")).isFalse();
    }

    @Test
    void theLabProfileSendsMailToTheLabMailpitButTheMailServerIsNotPartOfHealth() {
        AlertProperties alerts = context.getBean(AlertProperties.class);

        assertThat(alerts.mail().enabled()).isTrue();
        assertThat(alerts.mail().from()).isEqualTo("canarealm@lab.local");
        assertThat(alerts.mail().to()).containsExactly("secops@lab.local");
        assertThat(context.getBean(OutboxSender.class)).isNotNull();
        JavaMailSenderImpl mail = (JavaMailSenderImpl) context.getBean(JavaMailSender.class);
        assertThat(mail.getHost()).isEqualTo("localhost");
        assertThat(mail.getPort()).isEqualTo(1025);
        assertThat(mail.getJavaMailProperties()).containsEntry("mail.smtp.connectiontimeout", "5000")
                .containsEntry("mail.smtp.timeout", "10000").containsEntry("mail.smtp.writetimeout", "10000");
        assertThat(context.getEnvironment().getProperty("management.health.mail.enabled")).isEqualTo("false");
        assertThat(context.getBeanNamesForType(MailHealthIndicator.class)).isEmpty();
    }

    @Test
    void errorPagesExplainWhatHappenedWithoutAStackTrace() {
        Browser browser = new Browser("http://localhost:" + port);
        browser.signIn("admin", LAB_PASSWORD);

        HttpResponse<String> missing = browser.get("/no-such-page");
        HttpResponse<String> invalid = browser.get("/changes/not-a-number");
        HttpResponse<String> expired = browser.post("/problems/1/accept", Map.of("reason", "intended",
                "_csrf", "not-the-token"));

        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.body()).contains("<h1>Not found</h1>");
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(invalid.body()).contains("<h1>This page cannot be shown</h1>");
        assertThat(expired.statusCode()).isEqualTo(403);
        assertThat(expired.body()).contains("<h1>This form has expired</h1>");
        for (HttpResponse<String> response : List.of(missing, invalid, expired)) {
            assertThat(response.body()).doesNotContain("Exception").doesNotContain("at com.canarealm");
            assertThat(response.headers().firstValue("Content-Security-Policy")).isPresent();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/env", "/actuator/configprops", "/actuator/beans", "/actuator/heapdump"})
    void sensitiveActuatorEndpointsAreNeitherOpenNorExposed(String path) {
        Browser browser = new Browser("http://localhost:" + port);
        HttpResponse<String> anonymous = browser.get(path);

        assertThat(anonymous.statusCode()).isEqualTo(302);
        assertThat(Browser.location(anonymous)).endsWith("/login");
        browser.signIn("admin", LAB_PASSWORD);
        assertThat(browser.get(path).statusCode()).isEqualTo(404);
    }
}
