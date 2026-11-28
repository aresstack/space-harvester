package com.aresstack.spaceharvester.deck.files.windows;

import com.aresstack.spaceharvester.deck.files.local.DriveReconnect.Outcome;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MappedDriveReconnectTest {

    /** Inhalt von {@code reg export HKCU\Network\X}, wie Windows ihn schreibt (UTF-16LE mit Marke). */
    private static final String REG_FILE = "Windows Registry Editor Version 5.00\r\n\r\n"
            + "[HKEY_CURRENT_USER\\Network\\X]\r\n"
            + "\"ConnectionType\"=dword:00000001\r\n"
            + "\"RemotePath\"=\"\\\\\\\\server\\\\Büro\\\\Team Ordner\"\r\n"
            + "\"UserName\"=dword:00000000\r\n";

    private final List<List<String>> calls = new ArrayList<>();

    private MappedDriveReconnect reconnect(byte[] export, int regExit, WindowsCommand.Result netUse) {
        return new MappedDriveReconnect(true, (command, timeout) -> {
            calls.add(command);
            if (command.get(0).equals("reg")) {
                try {
                    Files.write(Path.of(command.get(3)), export);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return new WindowsCommand.Result(regExit, "");
            }
            return netUse;
        }, () -> Duration.ofSeconds(7));
    }

    private static byte[] utf16(String text) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(0xFF);
        bytes.write(0xFE);
        bytes.writeBytes(text.getBytes(StandardCharsets.UTF_16LE));
        return bytes.toByteArray();
    }

    @Test
    void aRememberedDisconnectedDriveIsConnectedAgainWithItsStoredUncPathIncludingUmlauts() {
        Outcome outcome = reconnect(utf16(REG_FILE), 0, new WindowsCommand.Result(0, ""))
                .reconnect("x:\\Projekte");

        assertThat(outcome).isEqualTo(Outcome.restored());
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0)).startsWith("reg", "export", "HKCU\\Network\\X").endsWith("/y");
        assertThat(calls.get(1)).containsExactly("net", "use", "X:", "\\\\server\\Büro\\Team Ordner");
        // die temporäre Exportdatei ist wieder weg
        assertThat(Path.of(calls.get(0).get(3))).doesNotExist();
    }

    @Test
    void aDriveWithoutStoredMappingStaysNotFound() {
        Outcome outcome = reconnect(new byte[0], 1, new WindowsCommand.Result(0, "")).reconnect("Q:\\");

        assertThat(outcome.attempted()).isFalse();
        assertThat(calls).hasSize(1);
    }

    @Test
    void aFailedNetUseNamesDriveUncPathAndWindowsReason() {
        Outcome outcome = reconnect(utf16(REG_FILE), 0,
                new WindowsCommand.Result(2, "\r\nSystemfehler 53 aufgetreten.\r\n")).reconnect("X:");

        assertThat(outcome.isFailed()).isTrue();
        assertThat(outcome.problem()).isEqualTo("Netzlaufwerk X: (\\\\server\\Büro\\Team Ordner) ließ sich "
                + "nicht wiederherstellen: Systemfehler 53 aufgetreten.");
    }

    @Test
    void uncPathsAndOtherSystemsAreNotTouched() {
        assertThat(reconnect(new byte[0], 0, null).reconnect("\\\\server\\freigabe").attempted()).isFalse();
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
        assertThat(MappedDriveReconnect.remotePath("\"RemotePath\"=\"\\\\\\\\h\\\\s\"")).contains("\\\\h\\s");
        assertThat(MappedDriveReconnect.remotePath("\"RemotePath\"=\"\"")).isEmpty();
        assertThat(MappedDriveReconnect.remotePath("nichts")).isEmpty();
        assertThat(MappedDriveReconnect.decode("\"RemotePath\"=\"x\"".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("\"RemotePath\"=\"x\"");
    }
}
