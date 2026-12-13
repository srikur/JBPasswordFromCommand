# Password from Command

A PyCharm plugin that adds **Password from Command** to the Authentication menu in Database Tools and SQL. Each new JDBC connection runs your command and uses its standard output as the password. Reusing an open session does not fetch another password.

## Install and connect

1. Build with `./build.sh` or use the existing `build/PasswordFromCommand.jar`.
2. In PyCharm, open **Settings → Plugins → ⚙ → Install Plugin from Disk**. Select the JAR and restart if prompted. Enable **Database Tools and SQL** if needed.
3. In **Database**, open your data source's properties. Set **Authentication** to **Password from Command**, enter the database **User**, and fill in **Password command**.
4. Click **Test Connection**. Check the command and destination in the approval dialog. Approve only commands and database configurations you trust. Click **Apply** to save the data source.

For example, if a generic password is already stored in macOS Keychain under the service `dev-postgres` and account `alice`, use this command with database user `alice`.

```sh
/usr/bin/security find-generic-password -s dev-postgres -a alice -w
```

For a local script, use an absolute path or quote a path relative to your home directory.

```sh
"$HOME/bin/get-db-password" development
```

## Execution and storage

- The command runs as the IDE user through `/bin/sh -c` from the user's home directory. It inherits the IDE environment. Interactive shell aliases and startup files may be unavailable. Use absolute executable paths and a helper that works without terminal input.
- Print one nonempty UTF-8 line to stdout and exit with code zero within 30 seconds. The limit is 64 KiB including the optional final LF or CRLF. Spaces are preserved. Stderr is discarded. On timeout the plugin stops the shell and attempts to stop its descendants where permitted. Avoid background jobs.
- **The command text is part of the data source configuration and may be shared.** Keep secrets out of the command, arguments and JDBC URL. Avoid scripts in untrusted repositories. The plugin supplies the returned password to JDBC in memory and does not save it to Password Safe or log it.
- The IDE stores a local approval hash covering project, driver class, configured URL, user and command. Changing any of these requires fresh approval. Matching configurations reuse approval. Changes to a referenced script, driver binary, SSH tunnel or other connection options do not trigger another prompt.
- If the command fails, check its exit code in a terminal and verify the IDE can access the same executable and environment. Disconnect and reconnect to refresh an expired password.

## Development

Built against PyCharm 2026.3.0.2 (PY-263.7307.351) on macOS. The plugin descriptor targets builds from 263.7307 through 263.*. Other builds and operating systems have not been tested.

The build uses Bash, Python 3, the bundled Java compiler and the installed Database Tools libraries. It looks in `~/Applications` and `/Applications`. For a different installation, run

```sh
IDE_HOME="/path/to/PyCharm.app/Contents" ./build.sh
```

Set `JDK_HOME` to a JDK 25 home if the IDE runtime lacks javac. No Gradle or dependency downloads are required. The script packages the plugin and runs tests against the JAR with simulated connection objects and real shell subprocesses.

For a live smoke test, use a disposable database account with a working password helper. Test once with the command rejected, then approve it and verify the connection. Disconnect, rotate the test password in the database and helper, and reconnect without editing the data source.
