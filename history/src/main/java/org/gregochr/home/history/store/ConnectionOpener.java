package org.gregochr.home.history.store;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;

/** Opens one JDBC connection; a seam for tests, which fail or drop it at a chosen step. */
@FunctionalInterface
public interface ConnectionOpener {

    /**
     * Opens a connection.
     *
     * @param url the JDBC URL
     * @param properties the driver's properties
     * @return the connection
     * @throws SQLException if it cannot be opened
     */
    Connection open(String url, Properties properties) throws SQLException;
}
