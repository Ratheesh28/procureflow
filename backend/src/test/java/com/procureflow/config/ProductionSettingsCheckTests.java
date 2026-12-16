package com.procureflow.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.env.MockEnvironment;

class ProductionSettingsCheckTests {

    private final String secret = "test-" + UUID.randomUUID();

    private MockEnvironment complete() {
        return new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:mysql://db.internal:3306/procureflow?sslMode=REQUIRED")
                .withProperty("spring.datasource.username", "procureflow_app")
                .withProperty("spring.datasource.password", secret)
                .withProperty("procureflow.seed.enabled", "false")
                .withProperty("server.servlet.session.cookie.secure", "true");
    }

    @Test
    void acceptsACompleteConfiguration() {
        assertThat(ProductionSettingsCheck.problems(complete())).isEmpty();
    }

    @Test
    void reportsEveryMissingDatabaseSetting() {
        MockEnvironment environment = new MockEnvironment()
                // As in application.properties when the variables are not set.
                .withProperty("spring.datasource.url", "${DB_URL}")
                .withProperty("spring.datasource.username", "${DB_USERNAME}")
                .withProperty("server.servlet.session.cookie.secure", "true");

        assertThat(ProductionSettingsCheck.problems(environment))
                .containsExactly("DB_URL is not set", "DB_USERNAME is not set", "DB_PASSWORD is not set");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "spring.datasource.url | mysql://db:3306/procureflow | must start with jdbc:mysql://",
            "spring.datasource.url | jdbc:mysql://db:3306/p?password=abc | must not contain a user name or password",
            "spring.datasource.url | jdbc:mysql://a:b@db:3306/p | must not contain a user name or password",
            "spring.datasource.url | jdbc:mysql://db:3306/p?sslMode=DISABLED | must not switch TLS off",
            "spring.datasource.username | root | not root",
            "procureflow.seed.enabled | true | seeding must stay off",
            "server.servlet.session.cookie.secure | false | cookie must be Secure" })
    void refusesAnUnsafeSettingWithoutRepeatingSecrets(String name, String value, String expected) {
        MockEnvironment environment = complete();
        environment.setProperty(name, value);

        assertThat(ProductionSettingsCheck.problems(environment))
                .singleElement().asString().contains(expected).doesNotContain(secret).doesNotContain("abc");
    }
}
