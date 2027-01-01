package asagiribeta.serverMarket.repository;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;

/** Standalone regression test; no Minecraft or external DB required. */
public final class TaskConnectionTest {
    private static final class Session {
        boolean valid = true;
        boolean closed;
        boolean failValidation;
        int validations;
        final Connection connection = (Connection) Proxy.newProxyInstance(
            Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (p, m, args) -> {
                switch (m.getName()) {
                    case "isClosed": return closed;
                    case "isValid":
                        validations++;
                        if (failValidation) throw new SQLException("connection lost");
                        return valid;
                    case "close": closed = true; return null;
                    default: throw new AssertionError(m.getName());
                }
            });
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Connection lifecycle regression");
    }

    public static void main(String[] args) throws SQLException {
        Session initial = new Session();
        Session replacement = new Session();
        Session restored = new Session();
        AtomicInteger opens = new AtomicInteger();
        try (TaskConnection holder = new TaskConnection(initial.connection, true, () -> {
            int n = opens.incrementAndGet();
            if (n == 1) return replacement.connection;
            if (n == 2) throw new SQLException("database offline");
            return restored.connection;
        })) {
            check(holder.beforeTask() == initial.connection);
            check(holder.current() == initial.connection && opens.get() == 0);
            initial.valid = false; // Simulate MySQL wait_timeout.
            check(holder.beforeTask() == replacement.connection);
            check(initial.closed && holder.current() == replacement.connection && opens.get() == 1);
            replacement.failValidation = true;
            try {
                holder.beforeTask();
                throw new AssertionError("Expected failed connection attempt");
            } catch (SQLException expected) {
                check(opens.get() == 2 && replacement.closed);
            }
            check(holder.beforeTask() == restored.connection);
            check(holder.current() == restored.connection && opens.get() == 3);
        }
        check(restored.closed);
        Session sqlite = new Session();
        try (TaskConnection holder = new TaskConnection(sqlite.connection, false, () -> {
            throw new AssertionError("SQLite should not reconnect");
        })) {
            check(holder.beforeTask() == sqlite.connection && sqlite.validations == 0);
        }
        check(sqlite.closed);
        System.out.println("TaskConnection lifecycle test passed");
    }
}
