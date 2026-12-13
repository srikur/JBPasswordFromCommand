package dev.srikur.db;

import com.intellij.database.dataSource.DatabaseConnectionInterceptor.ProtoConnection;
import com.intellij.database.dataSource.DatabaseConnectionPoint;
import dev.srikur.db.CommandAuthProvider.Request;

import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;

class PluginTest {
    public static void main(String[] args) throws InterruptedException {
        var provider = new CommandAuthProvider();
        var params = provider.getAuthParams(null);
        assert params.size() == 2;
        assert params.get(0).getId().equals("user");
        assert params.get(1).getId().equals(CommandAuthProvider.COMMAND);

        var request = new Request("project", "driver", "jdbc:test", "alice", "printf sample");
        assert !request.key().contains("sample");
        assert !request.key().equals(new Request("project", "driver", "jdbc:other", "alice", "printf sample").key());
        assert !request.key().equals(new Request("project", "driver", "jdbc:test", "alice", "printf other").key());
        fails(() -> new Request("", "driver", "jdbc:test", "alice", "echo\nother").key(), "control");

        var fields = new HashMap<>(Map.of("user", request.user(), CommandAuthProvider.COMMAND, request.command()));
        var properties = new HashMap<String, String>();
        var point = stub(DatabaseConnectionPoint.class, (method, values) -> switch (method) {
            case "getUrl" -> request.url();
            case "getDriverClass" -> request.driver();
            case "getAdditionalProperty" -> fields.get(values[0]);
            case "getAuthProviderId" -> fields.getOrDefault("auth", "other");
            default -> throw new AssertionError(method);
        });
        var proto = stub(ProtoConnection.class, (method, values) -> switch (method) {
            case "getConnectionPoint" -> point;
            case "getConnectionProperties" -> properties;
            case "getProject" -> null;
            default -> throw new AssertionError(method);
        });
        assert Boolean.FALSE.equals(provider.interceptConnection(proto, false, null));
        fails(() -> CommandAuthProvider.connect(proto, r -> { throw new IllegalStateException("denied"); }), "denied");
        assert properties.isEmpty();
        CommandAuthProvider.connect(proto, r -> { assert r.command().equals(request.command()); });
        assert properties.equals(Map.of("user", "alice", "password", "sample"));
        fields.put(CommandAuthProvider.COMMAND, "printf '  new $value  \\r\\n'");
        CommandAuthProvider.connect(proto, r -> {});
        assert properties.get("password").equals("  new $value  ");
        fields.put("auth", provider.getId());
        fields.put(CommandAuthProvider.COMMAND, "");
        try {
            BuildersKt.<Boolean>runBlocking(EmptyCoroutineContext.INSTANCE,
                    (scope, continuation) -> provider.interceptConnection(proto, false, continuation));
            throw new AssertionError("Missing command accepted");
        } catch (IllegalArgumentException expected) {
            assert expected.getMessage().contains("Enter a password command");
        }
        Duration limit = Duration.ofSeconds(3);
        fails(() -> PasswordCommand.run("printf private; echo private >&2; exit 9", limit), "exit code 9");
        fails(() -> PasswordCommand.run("true", limit), "nonempty");
        fails(() -> PasswordCommand.run("printf 'private\\nextra'", limit), "nonempty");
        fails(() -> PasswordCommand.run("head -c 65537 /dev/zero", limit), "64 KiB");
        fails(() -> PasswordCommand.run("sleep 5", Duration.ofMillis(100)), "timed out");
        System.out.println("Plugin tests passed");
    }

    static <T> T stub(Class<T> type, BiFunction<String, Object[], Object> handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class[]{type},
                (proxy, method, args) -> handler.apply(method.getName(), args)));
    }

    static void fails(Runnable action, String message) {
        try {
            action.run();
            throw new AssertionError("Expected failure");
        } catch (IllegalStateException | IllegalArgumentException e) {
            assert e.getMessage().contains(message) && !e.getMessage().contains("private");
        }
    }
}
