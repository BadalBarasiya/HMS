package com.hotelmanagement.testsupport;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests the guard's decision logic with injected inputs: no database, no Spring, and the real
 * environment is never read.
 */
class TestDatabaseGuardTest {

    private static final String TEST_URL = "jdbc:postgresql://localhost:5432/hotel_management_test";
    private static final String DEV_URL = "jdbc:postgresql://localhost:5432/hotel_management";

    private static Map<String, String> env(String... keyValues) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private static Map<String, String> running(String... keyValues) {
        Map<String, String> map = env("RUN_POSTGRES_TESTS", "true");
        map.putAll(env(keyValues));
        return map;
    }

    private static ConditionEvaluationResult evaluate(Map<String, String> env, Map<String, String> props) {
        return TestDatabaseGuard.evaluate(env, props, file -> false);
    }

    private static IllegalStateException refused(Map<String, String> env, Map<String, String> props) {
        return assertThrows(IllegalStateException.class, () -> evaluate(env, props));
    }

    // ----- when the tests are not meant to run ------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"false", "TRUE", "yes", "1", ""})
    void isSkippedNotFailedWhenRunFlagIsNotExactlyTrue(String flag) {
        // Even with a dev URL the class is only skipped: nothing will run, so nothing can touch the database.
        ConditionEvaluationResult result = evaluate(env("RUN_POSTGRES_TESTS", flag, "DB_URL", DEV_URL), Map.of());
        assertTrue(result.isDisabled());
    }

    @Test
    void isSkippedWhenRunFlagIsAbsent() {
        assertTrue(evaluate(env(), Map.of()).isDisabled());
    }

    // ----- allowed ---------------------------------------------------------------------------------------------

    @Test
    void allowsExactlyTheTestDatabase() {
        assertFalse(evaluate(running("DB_URL", TEST_URL), Map.of()).isDisabled());
    }

    @Test
    void allowsTheTestDatabaseFromASystemProperty() {
        assertFalse(evaluate(running(), env("DB_URL", TEST_URL)).isDisabled());
    }

    @Test
    void allowsUrlParametersAndMultipleHosts() {
        assertFalse(evaluate(running("DB_URL",
                "jdbc:postgresql://db1:5432,db2:5432/hotel_management_test?ssl=true&currentSchema=public"),
                Map.of()).isDisabled());
    }

    @Test
    void allowsOverridesThatAlsoPointAtTheTestDatabase() {
        assertFalse(evaluate(running("DB_URL", TEST_URL, "SPRING_DATASOURCE_URL", TEST_URL, "FLYWAY_URL", TEST_URL),
                env("spring.datasource.url", TEST_URL)).isDisabled());
    }

    @Test
    void allowsHarmlessApplicationJson() {
        assertFalse(evaluate(running("DB_URL", TEST_URL, "SPRING_APPLICATION_JSON", "{\"server.port\":0}"),
                Map.of()).isDisabled());
    }

    // ----- refused: missing -------------------------------------------------------------------------------------

    @Test
    void failsWhenDbUrlIsMissing() {
        IllegalStateException failure = refused(running(), Map.of());
        assertTrue(failure.getMessage().contains("DB_URL is not set"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   "})
    void failsWhenDbUrlIsBlank(String blank) {
        refused(running("DB_URL", blank), Map.of());
    }

    // ----- refused: wrong database -------------------------------------------------------------------------------

    @Test
    void failsWhenDbUrlPointsAtTheDevelopmentDatabase() {
        IllegalStateException failure = refused(running("DB_URL", DEV_URL), Map.of());
        assertTrue(failure.getMessage().contains("'hotel_management'"), failure.getMessage());
        assertTrue(failure.getMessage().contains("hotel_management_test"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "hotel_management",
            "hotel_management_test2",
            "hotel_management_tests",
            "hotel_management_test_",
            "xhotel_management_test",
            "Hotel_Management_Test",
            "HOTEL_MANAGEMENT_TEST",
            "hotel_management_test%20",
            "hotel%5Fmanagement%5Ftest",
            "postgres"})
    void failsForAnyOtherDatabaseNameEvenWhenItLooksSimilar(String database) {
        refused(running("DB_URL", "jdbc:postgresql://localhost:5432/" + database), Map.of());
    }

    // ----- refused: cannot be parsed safely --------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {
            "not a url",
            "hotel_management_test",
            "postgresql://localhost:5432/hotel_management_test",
            "jdbc:mysql://localhost:5432/hotel_management_test",
            "jdbc:postgresql:hotel_management_test",
            "jdbc:postgresql://localhost:5432",
            "jdbc:postgresql://localhost:5432/",
            "jdbc:postgresql://localhost:5432/hotel_management_test/extra",
            "jdbc:postgresql://localhost:5432/hotel_management_test#fragment",
            " jdbc:postgresql://localhost:5432/hotel_management_test",
            "jdbc:postgresql://localhost:5432/hotel_management_test ",
            "jdbc:postgresql://localhost:5432/hotel_management_test\n"})
    void failsForMalformedUrls(String url) {
        refused(running("DB_URL", url), Map.of());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "service=other",
            "ssl=true&PGDBNAME=hotel_management",
            "dbname=hotel_management",
            "serv%69ce=other"})
    void failsWhenAUrlParameterCouldOverrideTheDatabaseName(String query) {
        refused(running("DB_URL", TEST_URL + "?" + query), Map.of());
    }

    // ----- refused: another source points elsewhere -----------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {
            "SPRING_DATASOURCE_URL",
            "SPRING_DATASOURCE_HIKARI_JDBCURL",
            "SPRING_FLYWAY_URL",
            "FLYWAY_URL"})
    void failsWhenAnEnvironmentOverrideTargetsTheDevelopmentDatabase(String variable) {
        refused(running("DB_URL", TEST_URL, variable, DEV_URL), Map.of());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "spring.datasource.url",
            "spring.datasource.hikari.jdbc-url",
            "spring.flyway.url",
            "flyway.url"})
    void failsWhenASystemPropertyOverrideTargetsTheDevelopmentDatabase(String property) {
        refused(running("DB_URL", TEST_URL), env(property, DEV_URL));
    }

    @Test
    void failsWhenEnvironmentAndSystemPropertyDisagree() {
        refused(running("DB_URL", TEST_URL), env("DB_URL", DEV_URL));
        refused(running("DB_URL", DEV_URL), env("DB_URL", TEST_URL));
    }

    @Test
    void failsWhenAnOverrideIsEmptyOrMalformed() {
        refused(running("DB_URL", TEST_URL, "SPRING_DATASOURCE_URL", ""), Map.of());
        refused(running("DB_URL", TEST_URL, "SPRING_FLYWAY_URL", "garbage"), Map.of());
    }

    // ----- refused: configuration that cannot be inspected -----------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"SPRING_CONFIG_LOCATION", "SPRING_CONFIG_ADDITIONAL_LOCATION", "SPRING_CONFIG_IMPORT"})
    void failsWhenExtraConfigLocationsAreSetThroughTheEnvironment(String variable) {
        refused(running("DB_URL", TEST_URL, variable, "file:./other/"), Map.of());
    }

    @ParameterizedTest
    @ValueSource(strings = {"spring.config.location", "spring.config.additional-location", "spring.config.import"})
    void failsWhenExtraConfigLocationsAreSetThroughSystemProperties(String property) {
        refused(running("DB_URL", TEST_URL), env(property, "file:./other/"));
    }

    @Test
    void failsWhenApplicationJsonConfiguresTheDatasourceOrFlyway() {
        refused(running("DB_URL", TEST_URL, "SPRING_APPLICATION_JSON",
                "{\"spring\":{\"datasource\":{\"url\":\"x\"}}}"), Map.of());
        refused(running("DB_URL", TEST_URL), env("spring.application.json", "{\"spring.flyway.url\":\"x\"}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"application.yml", "application.properties", "config/application.yml"})
    void failsWhenALocalConfigFileCouldOverrideTheDatasource(String file) {
        assertThrows(IllegalStateException.class, () -> TestDatabaseGuard.evaluate(
                running("DB_URL", TEST_URL), Map.of(), file::equals));
    }

    // ----- failure messages are safe to print -------------------------------------------------------------------------

    @Test
    void failureMessagesNeverContainTheUrlOrItsCredentials() {
        String url = "jdbc:postgresql://secret-host.internal:5432/hotel_management?user=admin&password=s3cr3t-pw";
        IllegalStateException failure = refused(running("DB_URL", url), Map.of());

        assertFalse(failure.getMessage().contains("s3cr3t-pw"), failure.getMessage());
        assertFalse(failure.getMessage().contains("secret-host"), failure.getMessage());
        assertFalse(failure.getMessage().contains("admin"), failure.getMessage());
    }

    @Test
    void malformedUrlMessagesDoNotEchoTheValue() {
        IllegalStateException failure = refused(running("DB_URL", "garbage-with-password=hunter2"), Map.of());
        assertFalse(failure.getMessage().contains("hunter2"), failure.getMessage());
    }

    // ----- every PostgreSQL integration test class is protected -------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {
            "com.hotelmanagement.organization.PostgresIntegrationTest",
            "com.hotelmanagement.organization.OrganizationMembershipPersistenceTest",
            "com.hotelmanagement.organization.OrganizationMembershipApiIntegrationTest",
            "com.hotelmanagement.auth.verification.EmailVerificationIntegrationTest",
            "com.hotelmanagement.auth.verification.EmailVerificationCommitOrderIntegrationTest",
            "com.hotelmanagement.auth.verification.EmailVerificationLockWaitIntegrationTest",
            "com.hotelmanagement.email.NoSmtpWiringIntegrationTest",
            "com.hotelmanagement.email.NoSmtpDevelopmentLogWiringIntegrationTest",
            "com.hotelmanagement.invitation.OrganizationInvitationPersistenceTest",
            "com.hotelmanagement.invitation.InvitationServiceIntegrationTest",
            "com.hotelmanagement.invitation.InvitationServiceLockWaitIntegrationTest",
            "com.hotelmanagement.invitation.InvitationDecisionIntegrationTest",
            "com.hotelmanagement.invitation.InvitationDecisionLockWaitIntegrationTest",
            "com.hotelmanagement.invitation.InvitationDecisionApiIntegrationTest",
            "com.hotelmanagement.hotel.HotelModuleApiIntegrationTest",
            "com.hotelmanagement.hotel.HotelModulePersistenceIntegrationTest"})
    void everyPostgresIntegrationTestCarriesTheGuard(String className) throws Exception {
        Class<?> testClass = Class.forName(className);
        assertTrue(testClass.isAnnotationPresent(RequireTestDatabase.class),
                className + " must be annotated with @RequireTestDatabase");
    }
}
