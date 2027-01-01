package asagiribeta.serverMarket.repository;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Holds one JDBC session for the single database executor. Validate/reconnect
 * only before starting a task, never inside a transaction or by replaying SQL.
 */
final class TaskConnection implements AutoCloseable {
    @FunctionalInterface
    interface Factory {
        Connection open() throws SQLException;
    }

    private Connection active;
    private final boolean validate;
    private final Factory factory;

    TaskConnection(Connection initial, boolean validate, Factory factory) {
        this.active = initial;
        this.validate = validate;
        this.factory = factory;
    }

    Connection current() {
        if (active == null) throw new IllegalStateException("No active database connection");
        return active;
    }

    Connection beforeTask() throws SQLException {
        if (!validate) return current();
        if (active != null) {
            try {
                if (!active.isClosed() && active.isValid(3)) return active;
            } catch (SQLException ignored) {
                // The existing session could not be validated.
            }
            try {
                active.close();
            } catch (SQLException ignored) {
                // A server-closed session may also fail during close.
            }
            active = null;
        }
        // If opening fails, propagate it to this future; the next task can try again.
        active = factory.open();
        return active;
    }

    @Override
    public void close() throws SQLException {
        Connection old = active;
        active = null;
        if (old != null) old.close();
    }
}
