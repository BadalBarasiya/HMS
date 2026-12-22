package com.hotelmanagement.testsupport;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Refuses to let a PostgreSQL integration test class start unless every database URL that could be
 * used points at the database named exactly {@value #REQUIRED_DATABASE}.
 *
 * <h2>When it runs</h2>
 * This is a JUnit {@link ExecutionCondition}. JUnit evaluates execution conditions before it creates
 * the test instance and before any {@code @BeforeAll}/{@code @BeforeEach} callback. Spring's test
 * support only loads the application context while it prepares the test instance, so this check always
 * happens first: no Spring context, no datasource and no Flyway migration exist yet when it fails.
 * A failure is reported as a failed test class (JUnit wraps it in a ConditionEvaluationException),
 * never as a skip.
 *
 * <h2>What it checks</h2>
 * <ul>
 *   <li>If {@code RUN_POSTGRES_TESTS} is not exactly {@code true}, the class is skipped, as it would be
 *       by {@code @EnabledIfEnvironmentVariable}. That variable only decides whether the tests run;
 *       it proves nothing about which database they would use.</li>
 *   <li>Otherwise {@code DB_URL} (environment variable or system property) must be set.</li>
 *   <li>Every URL that could reach the datasource or Flyway must be a {@code jdbc:postgresql://host/name}
 *       URL whose database name is exactly {@value #REQUIRED_DATABASE}: {@code DB_URL}, plus any
 *       Spring or Flyway override such as {@code SPRING_DATASOURCE_URL}, {@code spring.datasource.url},
 *       {@code SPRING_FLYWAY_URL} or {@code FLYWAY_URL}. Anything else, or anything that cannot be
 *       parsed safely, fails.</li>
 *   <li>Configuration that could silently redirect the datasource and cannot be inspected here
 *       (extra config locations or imports, {@code SPRING_APPLICATION_JSON} mentioning the datasource or
 *       Flyway, an {@code application.*} file in the working directory) also fails.</li>
 * </ul>
 * Failure messages name the problem and, at most, the offending database name. They never contain the
 * URL, so credentials in a URL cannot leak into test output.
 */
public final class TestDatabaseGuard implements ExecutionCondition {

    public static final String REQUIRED_DATABASE = "hotel_management_test";

    private static final String RUN_FLAG = "RUN_POSTGRES_TESTS";

    /** jdbc:postgresql://host[:port][,host...]/database[?query] with nothing else around it. */
    private static final Pattern POSTGRES_URL =
            Pattern.compile("^jdbc:postgresql://([^/?#\\s]+)/([^/?#\\s]+)(?:\\?([^#\\s]*))?$");

    /** URL parameters that could change the database name after the path has been checked. */
    private static final Set<String> QUERY_KEYS_THAT_REDIRECT = Set.of("service", "pgdbname", "dbname");

    private static final List<String> EXTERNAL_CONFIG_ENV = List.of(
            "SPRING_CONFIG_LOCATION", "SPRING_CONFIG_ADDITIONAL_LOCATION", "SPRING_CONFIG_IMPORT");
    private static final List<String> EXTERNAL_CONFIG_PROPERTIES = List.of(
            "spring.config.location", "spring.config.additional-location", "spring.config.import");
    private static final List<String> LOCAL_CONFIG_FILES = List.of(
            "application.properties", "application.yml", "application.yaml",
            "config/application.properties", "config/application.yml", "config/application.yaml");

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        return evaluate(System.getenv(), systemProperties(), path -> Files.exists(Path.of(path)));
    }

    /** Pure logic with injected inputs, so it can be unit tested without touching the real environment. */
    static ConditionEvaluationResult evaluate(
            Map<String, String> env, Map<String, String> properties, Predicate<String> fileExists) {
        if (!"true".equals(env.get(RUN_FLAG))) {
            return ConditionEvaluationResult.disabled(RUN_FLAG + " is not 'true'");
        }
        validate(env, properties, fileExists);
        return ConditionEvaluationResult.enabled("Database URL points at " + REQUIRED_DATABASE);
    }

    static void validate(Map<String, String> env, Map<String, String> properties, Predicate<String> fileExists) {
        String envDbUrl = env.get("DB_URL");
        String propertyDbUrl = properties.get("DB_URL");
        if (isBlank(envDbUrl) && isBlank(propertyDbUrl)) {
            throw refuse("DB_URL is not set");
        }

        // Every value that can decide which database Spring or Flyway connects to.
        Map<String, String> urls = new LinkedHashMap<>();
        urls.put("environment variable DB_URL", envDbUrl);
        urls.put("system property DB_URL", propertyDbUrl);
        env.forEach((name, value) -> {
            String upper = name.toUpperCase(Locale.ROOT);
            boolean springUrl = (upper.startsWith("SPRING_DATASOURCE_") || upper.startsWith("SPRING_FLYWAY_"))
                    && upper.contains("URL");
            if (springUrl || upper.equals("FLYWAY_URL")) {
                urls.put("environment variable " + name, value);
            }
        });
        properties.forEach((name, value) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            boolean springUrl = (lower.startsWith("spring.datasource.") || lower.startsWith("spring.flyway."))
                    && lower.contains("url");
            if (springUrl || lower.equals("flyway.url")) {
                urls.put("system property " + name, value);
            }
        });
        urls.forEach((label, value) -> {
            if (value != null) {
                requireTestDatabase(label, value);
            }
        });

        // Configuration sources that could redirect the datasource and cannot be inspected here.
        for (String name : EXTERNAL_CONFIG_ENV) {
            if (env.get(name) != null) {
                throw refuse(name + " is set; additional config files could override the datasource");
            }
        }
        for (String name : EXTERNAL_CONFIG_PROPERTIES) {
            if (properties.get(name) != null) {
                throw refuse("system property " + name + " is set; additional config files could override the datasource");
            }
        }
        requireNoDatasourceInJson("SPRING_APPLICATION_JSON", env.get("SPRING_APPLICATION_JSON"));
        requireNoDatasourceInJson("spring.application.json", properties.get("spring.application.json"));
        for (String file : LOCAL_CONFIG_FILES) {
            if (fileExists.test(file)) {
                throw refuse("a local '" + file + "' exists and could override the datasource");
            }
        }
    }

    private static void requireTestDatabase(String source, String url) {
        Matcher matcher = POSTGRES_URL.matcher(url);
        if (!matcher.matches()) {
            throw refuse(source + " is not a recognizable PostgreSQL JDBC URL "
                    + "(expected jdbc:postgresql://host:port/" + REQUIRED_DATABASE + ")");
        }
        String database = matcher.group(2);
        if (!REQUIRED_DATABASE.equals(database)) {
            throw refuse(source + " points at database '" + printable(database) + "'");
        }
        String query = matcher.group(3);
        if (query != null) {
            for (String pair : query.split("&")) {
                String key = pair.split("=", 2)[0].toLowerCase(Locale.ROOT);
                if (key.contains("%") || QUERY_KEYS_THAT_REDIRECT.contains(key)) {
                    throw refuse(source + " has a URL parameter that could override the database name");
                }
            }
        }
    }

    private static void requireNoDatasourceInJson(String name, String json) {
        if (json == null) {
            return;
        }
        String lower = json.toLowerCase(Locale.ROOT);
        if (lower.contains("datasource") || lower.contains("flyway")) {
            throw refuse(name + " configures the datasource or Flyway and cannot be verified");
        }
    }

    private static IllegalStateException refuse(String reason) {
        return new IllegalStateException("Refusing to run PostgreSQL integration tests: " + reason
                + ". These tests may only use the database '" + REQUIRED_DATABASE + "'. "
                + "Set DB_URL to jdbc:postgresql://localhost:5432/" + REQUIRED_DATABASE
                + ", or unset " + RUN_FLAG + " to skip them.");
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** A database name is safe to show; strip anything unusual and keep it short. */
    private static String printable(String database) {
        String cleaned = database.replaceAll("[^A-Za-z0-9_.-]", "?");
        return cleaned.length() > 60 ? cleaned.substring(0, 60) + "..." : cleaned;
    }

    private static Map<String, String> systemProperties() {
        Map<String, String> properties = new LinkedHashMap<>();
        for (String name : System.getProperties().stringPropertyNames()) {
            properties.put(name, System.getProperty(name));
        }
        return properties;
    }
}
