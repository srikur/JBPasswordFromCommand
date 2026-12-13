package dev.srikur.db;

import com.intellij.database.dataSource.*;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import kotlin.Unit;

import javax.swing.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;
import kotlin.coroutines.Continuation;
import kotlinx.coroutines.Dispatchers;
import kotlinx.coroutines.InterruptibleKt;

import static com.intellij.database.dataSource.DatabaseAuthParameterBuilderHelper.*;

public final class CommandAuthProvider implements DatabaseAuthProvider {
    static final String COMMAND = "dev.srikur.passwordCommand";

    @Override public String getId() { return "dev.srikur.passwordFromCommand"; }
    @Override public String getDisplayName() { return "Password from Command"; }

    @Override
    public ApplicabilityLevel.Result getApplicability(DatabaseConnectionPoint point, ApplicabilityLevel level) {
        return ApplicabilityLevel.Result.APPLICABLE;
    }

    @Override
    public List<DatabaseAuthProviderParam<?>> getAuthParams(DatabaseConnectionConfig config) {
        return DatabaseAuthProviderParam.Companion.buildParams(scope -> {
            scope.userParam("user", "User", USER_NAME_SERIALIZER, removeParameterHandler("user"));
            scope.textParam(COMMAND, "Password command", null, additionalPropertySerializer(COMMAND), null);
            return Unit.INSTANCE;
        });
    }

    @Override
    public Object interceptConnection(ProtoConnection proto, boolean silent,
                                      Continuation<? super Boolean> continuation) {
        if (!getId().equals(proto.getConnectionPoint().getAuthProviderId())) return false;
        return InterruptibleKt.runInterruptible(Dispatchers.getIO(),
                () -> connect(proto, request -> approve(proto.getProject(), request)), continuation);
    }

    static boolean connect(ProtoConnection proto, Consumer<Request> approval) {
        var point = proto.getConnectionPoint();
        String command = point.getAdditionalProperty(COMMAND);
        if (command == null || command.isBlank()) {
            throw new IllegalArgumentException("Enter a password command.");
        }
        String user = LocalDataSource.getUsername(point);
        var project = proto.getProject();
        var request = new Request(project == null ? "" : project.getLocationHash(),
                point.getDriverClass(), point.getUrl(), user, command);
        approval.accept(request);
        String password = PasswordCommand.run(command, Duration.ofSeconds(30));
        var properties = proto.getConnectionProperties();
        if (!user.isEmpty()) properties.put("user", user);
        else properties.remove("user");
        properties.put("password", password);
        return true;
    }

    record Request(String project, String driver, String url, String user, String command) {
        String key() {
            try {
                var hash = MessageDigest.getInstance("SHA-256");
                for (String field : new String[]{project, driver, url, user, command}) {
                    if (field == null || field.codePoints().anyMatch(c ->
                            Character.isISOControl(c) || Character.getType(c) == Character.FORMAT)) {
                        throw new IllegalArgumentException("Missing connection details or invalid control characters.");
                    }
                    hash.update(field.getBytes(StandardCharsets.UTF_8));
                    hash.update((byte) 0);
                }
                return COMMAND + "." + HexFormat.of().formatHex(hash.digest());
            } catch (NoSuchAlgorithmException impossible) {
                throw new AssertionError(impossible);
            }
        }
    }

    private static void approve(Project project, Request request) {
        String key = request.key();
        var approvals = PropertiesComponent.getInstance();
        if (approvals.getBoolean(key)) return;
        ApplicationManager.getApplication().invokeAndWait(() -> {
            if (approvals.getBoolean(key)) return;
            if (new ApprovalDialog(project, request).showAndGet()) approvals.setValue(key, true);
        }, ModalityState.any());
        if (!approvals.getBoolean(key)) throw new IllegalStateException("Password command was not approved.");
    }

    private static final class ApprovalDialog extends DialogWrapper {
        private final Request request;

        ApprovalDialog(Project project, Request request) {
            super(project);
            this.request = request;
            setTitle("Allow Password Command?");
            setOKButtonText("Allow for This Connection");
            init();
            getRootPane().setDefaultButton(getButton(getCancelAction()));
        }

        @Override protected JComponent createCenterPanel() {
            var details = new JTextArea("""
                    This command can run arbitrary code as you on every connection.
                    Only allow it if you trust the entire command and destination.

                    Driver: %s
                    Database: %s
                    User: %s

                    /bin/sh command:
                    %s""".formatted(request.driver(), request.url(), request.user(), request.command()), 14, 65);
            details.setEditable(false);
            details.setLineWrap(true);
            details.setCaretPosition(0);
            return new JScrollPane(details);
        }
    }
}
