package ch.so.agi.jenkins.gretl;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.common.IdCredentials;
import com.cloudbees.plugins.credentials.common.StandardUsernamePasswordCredentials;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import hudson.AbortException;
import hudson.Extension;
import hudson.model.TaskListener;
import hudson.model.listeners.RunListener;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.logging.Logger;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.postgresql.Driver;

public final class GretlDatabase {
    private static final Logger LOG = Logger.getLogger(GretlDatabase.class.getName());

    private GretlDatabase() {}

    public static String prepare(WorkflowRun run) throws IOException {
        GretlBuild build = run.getAction(GretlBuild.class);
        if (build == null || build.getDatabaseUrl() == null) {
            return null;
        }
        String schema = schemaName(build);
        execute(run, build, "CREATE SCHEMA IF NOT EXISTS " + schema,
                "Das laufbezogene PostGIS-Schema konnte nicht vorbereitet werden.");
        String url = build.getDatabaseUrl();
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema + ",public";
    }

    public static void requireProcessingState(WorkflowRun run) throws IOException {
        GretlBuild build = run.getAction(GretlBuild.class);
        if (build == null || build.getDatabaseUrl() == null) {
            return;
        }
        String schema = schemaName(build);
        String error = "Der für die Fortsetzung benötigte Processing-Zustand fehlt.";
        try (var connection = connect(run, build, error);
                var statement = connection.prepareStatement(
                        "SELECT EXISTS (SELECT 1 FROM pg_catalog.pg_namespace WHERE nspname = ?)")) {
            statement.setString(1, schema);
            try (var rows = statement.executeQuery()) {
                if (rows.next() && rows.getBoolean(1)) {
                    return;
                }
            }
        } catch (SQLException e) {
            throw new AbortException(sqlError(error, e));
        } catch (IOException e) {
            throw new AbortException(error);
        }
        throw new AbortException(error);
    }

    private static String schemaName(GretlBuild build) throws IOException {
        String formId = build.getFormId();
        if (formId == null) {
            throw new IOException("Die Datenbankausführung benötigt eine eindeutige Laufkennung.");
        }
        try {
            return "gretl_" + UUID.fromString(formId).toString().replace("-", "");
        } catch (IllegalArgumentException e) {
            throw new IOException("Die Laufkennung für das PostGIS-Schema ist ungültig.");
        }
    }

    private static void execute(WorkflowRun run, GretlBuild build, String sql, String error) throws IOException {
        try (var connection = connect(run, build, error);
                var statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new IOException(sqlError(error, e));
        }
    }

    private static Connection connect(WorkflowRun run, GretlBuild build, String error) throws IOException, SQLException {
        String credentialsId = build.getDatabaseCredentialsId();
        if (credentialsId == null) {
            throw new IOException("Das Laufzeitprofil benötigt Jenkins Credentials für PostGIS.");
        }
        String url = build.getDatabaseUrl();
        // Resolve the same credential as the agent's native usernamePassword binding.
        if (!(CredentialsProvider.findCredentialById(credentialsId, IdCredentials.class, run)
                instanceof StandardUsernamePasswordCredentials credential)) {
            throw new IOException("Die Datenbank-Zugangsdaten des Laufzeitprofils sind für diesen Lauf nicht verfügbar.");
        }
        Properties properties = new Properties();
        properties.setProperty("user", credential.getUsername());
        properties.setProperty("password", credential.getPassword().getPlainText());
        properties.setProperty("connectTimeout", "5");
        properties.setProperty("socketTimeout", "15");
        try {
            Connection connection = new Driver().connect(url, properties);
            if (connection == null) {
                throw new IOException(error);
            }
            return connection;
        } finally {
            properties.clear();
        }
    }

    private static String sqlError(String error, SQLException failure) {
        String state = failure.getSQLState();
        return state != null && state.matches("[0-9A-Z]{5}") ? error + " SQLSTATE " + state : error;
    }

    @SuppressFBWarnings(value = "SQL_NONCONSTANT_STRING_PASSED_TO_EXECUTE",
            justification = "Schema is derived from a UUID; table identifiers are quoted by PostgreSQL format('%I.%I').")
    private static void remove(WorkflowRun run, GretlBuild build, String schema) throws IOException {
        String error = "Das Processing-Schema " + schema + " konnte nicht sicher entfernt werden.";
        try (var connection = connect(run, build, error); var statement = connection.createStatement()) {
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            connection.setAutoCommit(false);
            try {
                List<String> tables = processingTables(connection, schema);
                if (!tables.isEmpty()) {
                    statement.execute("LOCK TABLE ONLY " + String.join(", ONLY ", tables) + " IN ACCESS EXCLUSIVE MODE");
                    if (!tables.equals(processingTables(connection, schema))) {
                        throw new IOException(error);
                    }
                    statement.execute("DROP TABLE " + String.join(", ", tables) + " RESTRICT");
                }
                statement.execute("DROP SCHEMA IF EXISTS " + schema + " RESTRICT");
                connection.commit();
            } catch (IOException | SQLException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IOException(sqlError(error, e));
        }
    }

    private static List<String> processingTables(Connection connection, String schema) throws SQLException {
        // DROP TABLE also removes partitions implicitly, even in another schema under RESTRICT.
        try (var query = connection.prepareStatement("""
                SELECT pg_catalog.format('%I.%I', n.nspname, c.relname)
                FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = ? AND c.relkind = 'r' AND NOT EXISTS (
                    SELECT 1 FROM pg_catalog.pg_inherits i WHERE c.oid IN (i.inhrelid, i.inhparent)
                )
                ORDER BY c.relname
                """)) {
            query.setString(1, schema);
            try (var rows = query.executeQuery()) {
                List<String> names = new ArrayList<>();
                while (rows.next()) {
                    names.add(rows.getString(1));
                }
                return names;
            }
        }
    }

    @Extension
    public static final class Completed extends RunListener<WorkflowRun> {
        @Override
        public void onCompleted(WorkflowRun run, TaskListener listener) {
            GretlBuild build = run.getAction(GretlBuild.class);
            if (build == null || build.getDatabaseUrl() == null) {
                return;
            }
            try {
                remove(run, build, schemaName(build));
            } catch (IOException e) {
                LOG.warning(() -> run.getExternalizableId() + " – " + e.getMessage());
            }
        }
    }
}
