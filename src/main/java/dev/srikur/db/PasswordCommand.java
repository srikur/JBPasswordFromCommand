package dev.srikur.db;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.*;

final class PasswordCommand {
    private static final int LIMIT = 65536;

    static String run(String command, Duration timeout) {
        Process process;
        try {
            process = new ProcessBuilder("/bin/sh", "-c", command)
                    .directory(new java.io.File(System.getProperty("user.home")))
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (IOException e) {
            throw new IllegalStateException("Could not start /bin/sh for the password command.");
        }

        // Drain concurrently so a full pipe cannot prevent process exit.
        var output = new FutureTask<>(() -> {
            try (var stream = process.getInputStream()) {
                byte[] bytes = stream.readNBytes(LIMIT + 1);
                try {
                    if (bytes.length > LIMIT) throw new IOException();
                    return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                }
            }
        });
        Thread.startVirtualThread(output);
        try {
            process.getOutputStream().close();
            long deadline = System.nanoTime() + timeout.toNanos();
            if (!process.waitFor(timeout.toNanos(), TimeUnit.NANOSECONDS)) throw new TimeoutException();
            if (process.exitValue() != 0) {
                throw new IllegalStateException("Password command failed with exit code " + process.exitValue());
            }
            String value = output.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (value.endsWith("\r\n")) value = value.substring(0, value.length() - 2);
            else if (value.endsWith("\n")) value = value.substring(0, value.length() - 1);
            if (value.isEmpty() || value.contains("\n") || value.contains("\r") || value.indexOf(0) >= 0) {
                throw new IllegalStateException("Password command must print one nonempty line.");
            }
            return value;
        } catch (TimeoutException e) {
            throw new IllegalStateException("Password command timed out.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("Password command interrupted.");
        } catch (ExecutionException | IOException e) {
            throw new IllegalStateException("Cannot read password command output. Expected UTF-8 up to 64 KiB.");
        } finally {
            if (process.isAlive()) {
                try {
                    process.descendants().forEach(ProcessHandle::destroyForcibly);
                } catch (RuntimeException ignored) {
                    // macOS sandbox profiles may prohibit enumerating child processes.
                }
                process.destroyForcibly();
            }
            output.cancel(true);
        }
    }
}
