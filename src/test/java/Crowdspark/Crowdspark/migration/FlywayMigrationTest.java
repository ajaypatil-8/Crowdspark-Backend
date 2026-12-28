package Crowdspark.Crowdspark.migration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import java.sql.DriverManager;
import java.util.Set;
import java.util.HashSet;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Opt-in integration test: requires an empty, disposable PostgreSQL database. */
class FlywayMigrationTest {
    @Test
    void freshDatabaseMigratesThroughV18() throws Exception {
        String url = System.getenv("CS_MIGRATION_TEST_URL");
        assumeTrue(url != null && !url.isBlank(), "No disposable migration database configured");
        String user = System.getenv("CS_MIGRATION_TEST_USER");
        String password = System.getenv("CS_MIGRATION_TEST_PASSWORD");
        assertNotNull(user);
        assertNotNull(password);
        assertTrue(url.matches("jdbc:postgresql://(?:localhost|127\\.0\\.0\\.1):[0-9]+/crowdspark_migration_test"),
            "Only a disposable local test database is allowed");
        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement()) {
            try (var rs = statement.executeQuery("SELECT current_database()")) {
                assertTrue(rs.next());
                assertEquals("crowdspark_migration_test", rs.getString(1));
            }
            try (var rs = statement.executeQuery("SELECT count(*) FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND c.relkind IN ('r','p','S','v','m','f')")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "Refusing to migrate a nonempty test database");
            }
        }
        Flyway flyway = Flyway.configure().dataSource(url, user, password)
            .locations("classpath:db/migration").baselineOnMigrate(false)
            .cleanDisabled(true).load();
        Flyway throughV14 = Flyway.configure().dataSource(url, user, password)
            .locations("classpath:db/migration").target("14")
            .baselineOnMigrate(false).cleanDisabled(true).load();
        assertEquals(15, throughV14.migrate().migrationsExecuted);
        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement()) {
            assertEquals(1, statement.executeUpdate(
                "INSERT INTO public.categories (name, created_at) VALUES ('Phase 1 synthetic migration test', CURRENT_TIMESTAMP)"));
        }
        assertEquals(4, flyway.migrate().migrationsExecuted);
        flyway.validate();
        assertEquals(0, flyway.migrate().migrationsExecuted);
        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement();
             var rs = statement.executeQuery("SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'")) {
            Set<String> tables = new HashSet<>();
            while (rs.next()) tables.add(rs.getString(1));
            assertTrue(tables.containsAll(Set.of("users", "projects", "donations", "reward_claims", "project_fraud_checks", "kyc_document_ai_checks", "content_moderation_checks", "campaign_weekly_insights", "flyway_schema_history")));
        }
        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement();
             var rs = statement.executeQuery("SELECT count(*) FROM public.categories WHERE name='Phase 1 synthetic migration test'")) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1), "Upgrade must preserve existing data");
        }
    }
}
