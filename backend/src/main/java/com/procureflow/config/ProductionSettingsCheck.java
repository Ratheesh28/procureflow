package com.procureflow.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Stops the application before it opens a database connection or a port when the {@code prod} profile
 * is active and a required setting is missing or unsafe. Messages name the setting, never its value,
 * so nothing secret reaches the logs.
 */
public class ProductionSettingsCheck implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        Environment environment = event.getEnvironment();
        if (!environment.acceptsProfiles(Profiles.of("prod"))) {
            return;
        }
        List<String> problems = problems(environment);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Production configuration is not safe: " + String.join("; ", problems) + ".");
        }
    }

    static List<String> problems(Environment environment) {
        List<String> problems = new ArrayList<>();

        String url = value(environment, "spring.datasource.url");
        String lowerUrl = url.toLowerCase(Locale.ROOT);
        if (url.isEmpty()) {
            problems.add("DB_URL is not set");
        } else if (!lowerUrl.startsWith("jdbc:mysql://")) {
            problems.add("DB_URL must start with jdbc:mysql:// (a mysql:// URL does not work)");
        } else {
            if (lowerUrl.contains("password=") || lowerUrl.contains("user=") || lowerUrl.substring(13).contains("@")) {
                problems.add("DB_URL must not contain a user name or password (use DB_USERNAME and DB_PASSWORD)");
            }
            if (lowerUrl.contains("sslmode=disabled") || lowerUrl.contains("usessl=false")) {
                problems.add("DB_URL must not switch TLS off");
            }
        }

        String username = value(environment, "spring.datasource.username");
        if (username.isEmpty()) {
            problems.add("DB_USERNAME is not set");
        } else if (username.equalsIgnoreCase("root")) {
            problems.add("DB_USERNAME must be a restricted database user, not root");
        }
        if (value(environment, "spring.datasource.password").isEmpty()) {
            problems.add("DB_PASSWORD is not set");
        }

        if (Boolean.parseBoolean(value(environment, "procureflow.seed.enabled"))) {
            problems.add("demo data seeding must stay off (remove PROCUREFLOW_SEED_ENABLED)");
        }
        if (!Boolean.parseBoolean(value(environment, "server.servlet.session.cookie.secure"))) {
            problems.add("the session cookie must be Secure");
        }
        return problems;
    }

    /** Empty when the setting is missing or still contains an unresolved {@code ${...}} placeholder. */
    private static String value(Environment environment, String name) {
        try {
            String value = environment.getProperty(name);
            return value == null || value.contains("${") ? "" : value.trim();
        } catch (IllegalArgumentException unresolved) {
            return "";
        }
    }
}
