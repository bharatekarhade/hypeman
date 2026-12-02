package com.hypeman.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.hypeman.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** The public pages: no sign-in, and only for reading. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class WebPagesTests {
    @Autowired
    MockMvcTester mvc;

    @Test
    void thePrivacyPolicyLoadsWithoutSigningIn() {
        MvcTestResult page = mvc.get().uri("/privacy").exchange();
        assertThat(page).hasStatusOk();
        assertThat(page).hasForwardedUrl("/privacy.html");
        assertThat(mvc.get().uri("/privacy.html").exchange()).hasStatusOk().bodyText().contains("Privacy policy");
    }

    @Test
    void thePrivacyPolicyIsOnlyForReading() {
        assertThat(mvc.post().uri("/privacy").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void theIconLoadsWithoutSigningIn() throws Exception {
        MvcTestResult result = mvc.get().uri("/apple-touch-icon.png").exchange();

        assertThat(result).hasStatusOk().hasContentType("image/png");
    }
}
