package com.aresstack.spaceharvester.deck.files.windows;

import com.aresstack.spaceharvester.deck.files.local.DriveReconnect.Outcome;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MappedDriveReconnectTest {

    /** Ausgabe von {@code reg query HKCU\Network\X /v RemotePath} unter Windows. */
    private static final String REG_OUTPUT = "\r\nHKEY_CURRENT_USER\\Network\\X\r\n"
            + "    RemotePath    REG_SZ    \\\\server\\freigabe\\Team Ordner\r\n\r\n";

    private final List<List<String>> calls = new ArrayList<>();

    private MappedDriveReconnect reconnect(WindowsCommand.Result reg, WindowsCommand.Result netUse) {
        return new MappedDriveReconnect(true, (command, timeout) -> {
            calls.add(command);
            return command.get(0).equals("reg") ? reg : netUse;
        }, () -> Duration.ofSeconds(7));
    }

    @Test
    void aRememberedDisconnectedDriveIsConnectedAgainWithItsStoredUncPath() {
        Outcome outcome = reconnect(new WindowsCommand.Result(0, REG_OUTPUT), new WindowsCommand.Result(0, ""))
                .reconnect("x:\\Projekte");

        assertThat(outcome).isEqualTo(Outcome.restored());
        assertThat(calls).containsExactly(
                List.of("reg", "query", "HKCU\\Network\\X", "/v", "RemotePath"),
                List.of("net", "use", "X:", "\\\\server\\freigabe\\Team Ordner"));
    }

    @Test
    void aDriveWithoutStoredMappingStaysNotFound() {
        Outcome outcome = reconnect(new WindowsCommand.Result(1, "FEHLER: Der angegebene Registrierungsschlüssel "
                + "wurde nicht gefunden."), new WindowsCommand.Result(0, "")).reconnect("Q:\\");

        assertThat(outcome.attempted()).isFalse();
        assertThat(calls).hasSize(1);
    }

    @Test
    void aFailedNetUseNamesDriveUncPathAndWindowsReason() {
        Outcome outcome = reconnect(new WindowsCommand.Result(0, REG_OUTPUT),
                new WindowsCommand.Result(2, "\r\nSystemfehler 53 aufgetreten.\r\n")).reconnect("X:");

        assertThat(outcome.isFailed()).isTrue();
        assertThat(outcome.problem()).isEqualTo("Netzlaufwerk X: (\\\\server\\freigabe\\Team Ordner) ließ sich "
                + "nicht wiederherstellen: Systemfehler 53 aufgetreten.");
    }

    @Test
    void uncPathsAndOtherSystemsAreNotTouched() {
        assertThat(reconnect(null, null).reconnect("\\\\server\\freigabe").attempted()).isFalse();
        assertThat(new MappedDriveReconnect(false, (c, t) -> {
            throw new AssertionError("kein Aufruf außerhalb von Windows");
        }, () -> Duration.ofSeconds(1)).reconnect("X:\\").attempted()).isFalse();
        assertThat(calls).isEmpty();
    }

    @Test
    void driveLetterAndRemotePathAreParsed() {
        assertThat(MappedDriveReconnect.driveLetter("x:/a/b")).contains("X");
        assertThat(MappedDriveReconnect.driveLetter("/home/x")).isEmpty();
        assertThat(MappedDriveReconnect.driveLetter("xy:\\")).isEmpty();
        assertThat(MappedDriveReconnect.remotePath("    RemotePath    REG_EXPAND_SZ    \\\\h\\s  "))
                .contains("\\\\h\\s");
        assertThat(MappedDriveReconnect.remotePath("nichts")).isEmpty();
    }
}
