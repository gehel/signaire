package fr.ledcom.signaire.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.containers.Container;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.MountableFile;

import fr.ledcom.signaire.model.TestSigns;

/**
 * The Debian package (docs/design/debian-package.md), as an administrator installs it on a Raspberry Pi or a server:
 * in a Debian with systemd as its init and Java 27 from Adoptium's repository ({@code debian/Dockerfile}), of this
 * machine's architecture. The service, its hardening and the maintainer scripts run as they would there. One machine
 * for every step, in order: installed, used, given a new Java, upgraded, purged.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DebianPackageIT {

    private static final String PACKAGE = "/root/signaire.deb";
    private static final String SETTINGS = "/etc/signaire/application.properties";
    private static final String CACHE = "/var/cache/signaire/signaire.aot";
    private static final String AOT = "/usr/lib/signaire/bin/signaire-aot";
    private static final String PASSWORD = "correct horse";

    private static Path work;
    private static GenericContainer<?> debian;
    private static URI base;

    @BeforeAll
    static void installThePackage() throws Exception {
        work = Path.of(System.getProperty("signaire.it.work")).resolveSibling("it-debian");
        JavaProcess.deleteRecursively(work);
        Files.createDirectories(work);
        // named and kept: Docker builds it again from its cache
        debian = new GenericContainer<>(new ImageFromDockerfile("signaire-debian-it", false)
                .withFileFromClasspath("Dockerfile", "debian/Dockerfile"))
                .withPrivilegedMode(true)
                .withTmpFs(Map.of("/run", "rw", "/run/lock", "rw"))
                .withExposedPorts(8080)
                // not in /tmp: systemd mounts a file system of its own there
                .withCopyFileToContainer(MountableFile.forHostPath(debianPackage()), PACKAGE)
                .waitingFor(Wait.forSuccessfulCommand("systemctl is-active multi-user.target"));
        debian.start();
        base = URI.create("http://" + debian.getHost() + ":" + debian.getMappedPort(8080));
        run("apt-get", "install", "-y", PACKAGE);
    }

    @AfterAll
    static void keepTheLog() throws IOException, InterruptedException {
        if (debian != null) {
            Files.writeString(work.resolve("journal.log"),
                    debian.execInContainer("journalctl", "--no-pager").getStdout(), StandardCharsets.UTF_8);
            debian.stop();
        }
    }

    @Test
    @Order(1)
    void installsAServiceThatStartsAtBoot() throws Exception {
        assertThat(run("systemctl", "is-enabled", "signaire").strip()).isEqualTo("enabled");
        awaitSignaire("/", "<html");
        assertThat(run("systemctl", "show", "signaire", "--property=User", "--value").strip()).isEqualTo("signaire");
        // the settings may hold passwords
        assertThat(run("stat", "-c", "%U:%G %a", SETTINGS).strip()).isEqualTo("root:signaire 640");
        // Java from Adoptium, with the options of /etc/default/signaire and the cache made for this machine
        run(AOT, "check");
        assertThat(run("sh", "-c", "tr '\\0' ' ' < /proc/$(systemctl show signaire --property=MainPID --value)/cmdline"))
                .contains("/usr/lib/jvm/temurin-27-jre-", "-XX:AOTCache=" + CACHE, "-XX:MaxRAMPercentage=40");
    }

    @Test
    @Order(2)
    void keepsTheAccountsAndServesTheSignsOfItsBundles() throws Exception {
        Session.registered(base, "alice");
        assertThat(run("ls", "/var/lib/signaire/database")).contains("signaire.mv.db");

        DemoBundles.write(work.resolve("bundles"));
        debian.copyFileToContainer(MountableFile.forHostPath(work.resolve("bundles")), "/var/lib/signaire/bundles");
        run("chown", "-R", "signaire:signaire", "/var/lib/signaire/bundles");
        run("systemctl", "restart", "signaire");

        awaitSignaire("/?q=arbre", "href=\"/signs/" + TestSigns.ARBRE.uid() + "\"");
        loggedIn("alice");
    }

    @Test
    @Order(3)
    void makesItsStartUpCacheAgainForANewJava() throws Exception {
        String before = run("stat", "-c", "%y", CACHE);
        // a new Java, as far as the cache knows; dpkg runs the trigger as when a package changes /usr/lib/jvm
        run("sh", "-c", "touch /usr/lib/jvm/*/lib/modules");
        run("dpkg-trigger", "--no-await", "/usr/lib/jvm");
        run("dpkg", "--triggers-only", "--pending");

        assertThat(run("stat", "-c", "%y", CACHE)).isNotEqualTo(before);
        run(AOT, "check");
        awaitSignaire("/", "<html");
    }

    @Test
    @Order(4)
    void anUpgradeKeepsTheSettingsAndTheData() throws Exception {
        run("sed", "-i", "s/^signaire.accounts.admins=$/signaire.accounts.admins=alice/", SETTINGS);

        run("apt-get", "install", "-y", "--reinstall", PACKAGE);

        assertThat(run("cat", SETTINGS)).contains("signaire.accounts.admins=alice");
        awaitSignaire("/?q=arbre", "href=\"/signs/" + TestSigns.ARBRE.uid() + "\"");
        // an administrator, as the settings say
        assertThat(loggedIn("alice").get("/admin/sync").statusCode()).isEqualTo(200);
    }

    @Test
    @Order(5)
    void lintianHasNothingToSay() throws Exception {
        assertThat(run("lintian", "--fail-on", "warning", PACKAGE)).doesNotContain("E: ", "W: ");
    }

    @Test
    @Order(6)
    void purgingLeavesNothingBehind() throws Exception {
        run("apt-get", "purge", "-y", "signaire");

        Container.ExecResult left = debian.execInContainer("ls", "-d", "/etc/signaire", "/etc/default/signaire",
                "/usr/lib/signaire", "/usr/share/signaire", "/var/lib/signaire", "/var/cache/signaire",
                "/usr/lib/systemd/system/signaire.service");
        assertThat(left.getStdout()).isEmpty();
        assertThat(debian.execInContainer("systemctl", "cat", "signaire").getExitCode()).isNotZero();
    }

    /** The package of this build: the module deletes those of earlier builds. */
    private static Path debianPackage() throws IOException {
        try (Stream<Path> files = Files.list(Path.of(System.getProperty("signaire.debian.directory")))) {
            return files.filter(file -> file.getFileName().toString().matches("signaire_.*_all\\.deb"))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("no package: build signaire-debian first"));
        }
    }

    /** Runs a command in the machine as root, which must succeed; its output. */
    private static String run(String... command) throws IOException, InterruptedException {
        Container.ExecResult result = debian.execInContainer(command);
        assertThat(result.getExitCode())
                .as("%s%n%s%s", String.join(" ", command), result.getStdout(), result.getStderr())
                .isZero();
        return result.getStdout();
    }

    private static void awaitSignaire(String path, String expected) {
        Session anybody = new Session(base);
        await("Signaire answers " + path + ", see " + work.resolve("journal.log"))
                .atMost(Duration.ofMinutes(2))
                .pollInterval(Duration.ofMillis(500))
                .ignoreExceptionsInstanceOf(IOException.class)
                .untilAsserted(() -> {
                    HttpResponse<String> response = anybody.get(path);
                    assertThat(response.statusCode()).isEqualTo(200);
                    assertThat(response.body()).contains(expected);
                });
    }

    private static Session loggedIn(String username) throws IOException, InterruptedException {
        Session session = new Session(base);
        HttpResponse<String> login = session.post("/login", Map.of("username", username, "password", PASSWORD),
                "/login");
        assertThat(login.headers().firstValue("Location")).hasValueSatisfying(
                location -> assertThat(location).doesNotContain("error"));
        return session;
    }
}
