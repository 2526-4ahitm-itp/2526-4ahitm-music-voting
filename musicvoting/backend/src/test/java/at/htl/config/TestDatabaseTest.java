package at.htl.config;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the separation between test and dev data.
 *
 * <p>Backend tests insert and delete rows. If the %test datasource URL were lost, they would
 * silently run against the dev database {@code musicvoting} again and mess up the data of a
 * running {@code quarkus:dev}. This test fails fast in that case.</p>
 */
@QuarkusTest
class TestDatabaseTest {

    @Inject
    DataSource dataSource;

    /** The test profile must be connected to {@code musicvoting_test}, never to {@code musicvoting}. */
    @Test
    void testProfile_usesSeparateTestDatabase() throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT current_database()")) {
            assertTrue(rs.next(), "SELECT current_database() returned no row");
            assertEquals("musicvoting_test", rs.getString(1));
        }
    }
}
