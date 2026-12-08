package fr.ledcom.signaire.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/**
 * The database of each way to run the web application: PostgreSQL on servers, H2 in the state directory for the
 * standalone application and the Debian package (the {@code h2} profile).
 */
class DatabaseProfilesTest {

    /** The standalone profile writes its log file there. */
    private static final String STATE = Path.of("target/test-state").toAbsolutePath().toString();

    @Test
    void serversUsePostgresql() {
        assertThat(datasource()).startsWith("jdbc:postgresql:");
    }

    @Test
    void theH2ProfileKeepsTheDatabaseInTheStateDirectory() {
        assertThat(datasource("h2")).startsWith("jdbc:h2:file:" + STATE + "/database/signaire;MODE=PostgreSQL;");
    }

    @Test
    void theStandaloneApplicationUsesTheH2Profile() {
        assertThat(datasource("standalone")).isEqualTo(datasource("h2"));
    }

    /** The datasource of the profiles, from the configuration of the application: nothing is started. */
    private static String datasource(String... profiles) {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(Empty.class)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .profiles(profiles)
                // never the configuration of the user running the tests
                .run("--signaire.state.directory=" + STATE,
                        "--signaire.config.directory=target/test-config",
                        "--spring.config.additional-location=optional:file:target/test-config/")) {
            return context.getEnvironment().getRequiredProperty("spring.datasource.url");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Empty {
    }
}
