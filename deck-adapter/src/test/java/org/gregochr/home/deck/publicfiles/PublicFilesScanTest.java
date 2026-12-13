package org.gregochr.home.deck.publicfiles;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The public repository must hold no real address, hardware address or Sonos identifier in any non-source file
 * (PLAN section 8, STEP-6 6.0). {@link #theRepositoryHoldsNoRealIdentifier()} scans the real tree; every other test
 * plants a sample in a temporary directory, which is the proof that its rule fires (and that the allowed fakes pass).
 */
class PublicFilesScanTest {

    private static final Path REPOSITORY = Path.of("..").toAbsolutePath().normalize();

    @TempDir
    Path root;

    @Test
    void theRepositoryHoldsNoRealIdentifier() throws IOException {
        List<Path> files = PublicFilesScanner.filesUnder(REPOSITORY);
        List<String> problems = scan(REPOSITORY, files);

        assertThat(files).as("the scan found the repository's documents").contains(
            REPOSITORY.resolve("docs").resolve("PLAN.md"), REPOSITORY.resolve("config.example.yaml"));
        assertThat(problems).as("real identifiers in public files").isEmpty();
    }

    @Test
    void anAddressOutsideLoopbackAndRfc5737IsRejected() throws IOException {
        assertThat(plantedProblems("docs/a.md", "the bridge is at 10.20.30.40 on the LAN"))
            .singleElement().asString().contains("docs/a.md:1:").contains("10.20.30.40");
        assertThat(plantedProblems("docs/a.md", "a LAN address 192.168.1.10 and 172.20.0.5"))
            .hasSize(2);
    }

    @Test
    void loopbackAndTheDocumentationRangesAreAllowed() throws IOException {
        assertThat(plantedProblems("docs/a.md",
            "127.0.0.1 192.0.2.7 198.51.100.7 203.0.113.7 239.255.255.250 224.0.0.251")).isEmpty();
    }

    @Test
    void theAnyAddressIsAllowedInABindStatementOnly() throws IOException {
        assertThat(plantedProblems("docs/a.md", "never bind to 0.0.0.0 here")).isEmpty();
        assertThat(plantedProblems("docs/a.md", "the listener is on 0.0.0.0:3400")).isEmpty();
        assertThat(plantedProblems("docs/a.md", "the bridge is 0.0.0.0")).singleElement().asString()
            .contains("0.0.0.0");
    }

    @Test
    void aRangeNameWithItsPrefixLengthIsAllowedButAnAddressInItIsNot() throws IOException {
        assertThat(plantedProblems("docs/a.md", "refuses 172.16.0.0/12 and 169.254.0.0/16")).isEmpty();
        assertThat(plantedProblems("docs/a.md", "refuses 172.16.0.0 on its own")).hasSize(1);
        assertThat(plantedProblems("docs/a.md", "refuses 172.16.0.0/13")).hasSize(1);
    }

    @Test
    void aTailscaleAddressIsRejectedWhereverItIsWritten() throws IOException {
        assertThat(plantedProblems("docs/a.md", "reach it at 100.101.102.103"))
            .singleElement().asString().contains("Tailscale").contains("100.101.102.103");
        assertThat(plantedProblems("docs/a.md", "reach it at 100.64.0.1 or 100.127.255.254")).hasSize(2);
        assertThat(plantedProblems("docs/a.md", "reach it at 100.63.0.1")).singleElement().asString()
            .doesNotContain("Tailscale");
    }

    @Test
    void aNumberThatCannotBeAnAddressIsIgnored() throws IOException {
        assertThat(plantedProblems("docs/a.md", "version 10.300.1.1 of the thing")).isEmpty();
    }

    @Test
    void aMacAddressIsRejectedWithEitherSeparator() throws IOException {
        assertThat(plantedProblems("docs/a.md", "mac 00:17:88:ab:cd:ef")).singleElement().asString()
            .contains("hardware address");
        assertThat(plantedProblems("docs/a.md", "mac 00-17-88-AB-CD-EF")).hasSize(1);
    }

    @Test
    void anEui64IsRejected() throws IOException {
        assertThat(plantedProblems("docs/a.md", "eui 00:17:88:ff:fe:ab:cd:ef")).singleElement().asString()
            .contains("hardware address");
    }

    @Test
    void aLongColonSeparatedFingerprintIsNotAHardwareAddress() throws IOException {
        String fingerprint = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55";

        assertThat(plantedProblems("docs/a.md", "SHA-256 " + fingerprint)).isEmpty();
    }

    @Test
    void aSonosPlayerIdIsRejectedUnlessItIsAFake() throws IOException {
        assertThat(plantedProblems("docs/a.md", "player RINCON_AB12CD34EF5601400")).singleElement().asString()
            .contains("RINCON_AB12CD34EF5601400");
        assertThat(plantedProblems("docs/a.md", "player rincon_ab12cd34ef5601400")).hasSize(1);
        assertThat(plantedProblems("docs/a.md", "sid uuid:RINCON_AB12CD34EF5601400_sub0000000001")).hasSize(1);
        assertThat(plantedProblems("docs/a.md", "RINCON_0000000000NN01400 RINCON_00000000000501400")).isEmpty();
        assertThat(plantedProblems("docs/a.md", "the `RINCON_` prefix")).isEmpty();
    }

    @Test
    void aSonosHouseholdIdIsRejectedUnlessItIsAFake() throws IOException {
        assertThat(plantedProblems("docs/a.md", "household Sonos_AbC123xyz")).singleElement().asString()
            .contains("Sonos_AbC123xyz");
        assertThat(plantedProblems("docs/a.md", "household Sonos_FAKEHOUSEHOLD000000000001")).isEmpty();
    }

    @Test
    void aUuidValueWithRealLookingHexIsRejectedUnlessItIsAFake() throws IOException {
        assertThat(plantedProblems("docs/a.md", "uuid:5f3a9c1e-8b2d-4e6f-9a01-7c3d5b2e8f40")).singleElement()
            .asString().contains("uuid:");
        assertThat(plantedProblems("docs/a.md", "uuid:5f3a9c1e8b2d4e6f")).hasSize(1);
        assertThat(plantedProblems("docs/a.md", "uuid:00000000-0000-0000-0000-000000000001")).isEmpty();
        assertThat(plantedProblems("docs/a.md", "values sit in `uuid:` strings")).isEmpty();
    }

    @Test
    void aCompanionExportKeyThatHoldsASurfaceOrSerialIsRejectedUnderCompanionOnly() throws IOException {
        String json = "{\"surfaces\": {}, \"userconfig\": {}, \"serial\": \"x\"}";

        assertThat(plantedProblems("companion/export.json", json)).hasSize(3);
        assertThat(plantedProblems("companion/export.yaml", "surfaces:\n  deck: {}")).hasSize(1);
        assertThat(plantedProblems("companion/export.yaml", "serialNumber: 1")).hasSize(1);
        assertThat(plantedProblems("docs/export.json", json)).isEmpty();
        assertThat(plantedProblems("companion/README.md", "The template has no surfaces section.")).isEmpty();
    }

    @Test
    void everyFileUnderCompanionAndPactsIsScannedWhateverItsName() throws IOException {
        assertThat(plantedProblems("companion/export.companionconfig", "ip 10.1.1.1")).hasSize(1);
        assertThat(plantedProblems("pacts/deck.pact", "ip 10.1.1.1")).hasSize(1);
        assertThat(plantedProblems("docs/notes.dat", "ip 10.1.1.1")).isEmpty();
    }

    @Test
    void everyTextFileTypeIsScanned() throws IOException {
        for (String name : List.of("a.md", "a.yaml", "a.yml", "a.json", "a.txt", "a.sh", "deck/deeper/b.MD")) {
            assertThat(plantedProblems(name, "ip 10.1.1.1")).as(name).hasSize(1);
        }
    }

    @Test
    void sourceBuildAndLocalDirectoriesAreSkipped() throws IOException {
        for (String skipped : List.of("deck-adapter/src/test/a.md", "target/a.md", ".git/a.md", ".claude/a.md",
            "node_modules/a.md", "secrets/a.md", "sonos-service/private-captures/a.json", "src/a.md",
            "companion/src/a.json", "config.yaml", ".env.local")) {
            assertThat(plantedProblems(skipped, "ip 10.1.1.1")).as(skipped).isEmpty();
        }
        assertThat(plantedProblems("deck/config.yaml", "ip 10.1.1.1")).as("only the root config is local").hasSize(1);
    }

    @Test
    void aFileThatIsNotUtf8CannotBeScannedSoItIsAProblem() throws IOException {
        Path file = root.resolve("companion/export.bin");
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[] {(byte) 0xC3, (byte) 0x28});

        assertThat(scan(root, PublicFilesScanner.filesUnder(root))).singleElement().asString()
            .contains("companion/export.bin").contains("not valid UTF-8");
    }

    @Test
    void aProblemNamesItsFileAndLine() throws IOException {
        assertThat(plantedProblems("docs/a.md", "clean\nclean\nip 10.1.1.1")).singleElement().asString()
            .startsWith("docs/a.md:3: ");
    }

    /** Replaces whatever an earlier call planted with one file, then scans the temporary tree. */
    private List<String> plantedProblems(String relative, String content) throws IOException {
        clear();
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        return scan(root, PublicFilesScanner.filesUnder(root));
    }

    private void clear() throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                if (!path.equals(root)) {
                    Files.delete(path);
                }
            }
        }
    }

    private static List<String> scan(Path base, List<Path> files) throws IOException {
        List<String> problems = new ArrayList<>();
        for (Path file : files) {
            problems.addAll(PublicFilesScanner.problemsIn(base, file));
        }
        return problems;
    }
}
