package fr.ledcom.signaire.it;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.openqa.selenium.BuildInfo;

/**
 * The browser of {@link BrowserIT} follows the Selenium of the Spring Boot BOM, which Dependabot updates with Spring
 * Boot: no one notices the image falling behind otherwise.
 */
class BrowserImageTest {

    @Test
    void theBrowserImageHasTheSeleniumVersionOfTheClient() {
        assertThat(BrowserIT.CHROMIUM)
                .startsWith("selenium/standalone-chromium:" + new BuildInfo().getReleaseLabel() + "-");
    }
}
