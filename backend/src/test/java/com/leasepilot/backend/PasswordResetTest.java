package com.leasepilot.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.ResultActions;

import com.leasepilot.backend.model.AppUser;
import com.leasepilot.backend.model.PasswordResetToken;
import com.leasepilot.backend.model.Role;
import com.leasepilot.backend.repository.AppUserRepository;
import com.leasepilot.backend.repository.PasswordResetTokenRepository;

// "Forgot password": the emailed link works once, expires, and never reveals who has an account.
class PasswordResetTest extends IntegrationTest {

    @Autowired
    AppUserRepository userRepository;

    @Autowired
    PasswordResetTokenRepository tokenRepository;

    @Autowired
    PasswordEncoder passwordEncoder;

    AppUser user;

    @BeforeEach
    void setUp() {
        user = new AppUser(TestData.uniqueEmail("owner"), "Olivia Owner", Role.MANAGER);
        user.setPasswordHash(passwordEncoder.encode("old-password"));
        userRepository.save(user);
    }

    @Test
    void emailedLinkSetsANewPasswordOnce() throws Exception {
        forgotPassword(user.getEmail()).andExpect(status().isOk());
        String token = tokenFromEmail();

        resetPassword(token, "new-password").andExpect(status().isNoContent());
        assertThat(passwordEncoder.matches("new-password", user.getPasswordHash())).isTrue();

        // The same link can't be used again
        resetPassword(token, "third-password").andExpect(status().isBadRequest());
        assertThat(passwordEncoder.matches("new-password", user.getPasswordHash())).isTrue();
    }

    @Test
    void onlyAHashOfTheTokenIsStored() throws Exception {
        forgotPassword(user.getEmail()).andExpect(status().isOk());
        String token = tokenFromEmail();

        assertThat(tokenRepository.findByTokenHash(sha256(token))).isPresent();
        assertThat(tokenRepository.findByTokenHash(token)).isEmpty();
    }

    @Test
    void expiredLinkIsRefused() throws Exception {
        tokenRepository.save(new PasswordResetToken(user, sha256("old-link"), Instant.now().minusSeconds(60)));

        resetPassword("old-link", "new-password").andExpect(status().isBadRequest());
        assertThat(passwordEncoder.matches("old-password", user.getPasswordHash())).isTrue();
    }

    @Test
    void madeUpLinkIsRefused() throws Exception {
        resetPassword("not-a-real-token", "new-password").andExpect(status().isBadRequest());
    }

    @Test
    void unknownEmailGetsTheSameAnswerButNoEmail() throws Exception {
        forgotPassword("nobody@test.example.com").andExpect(status().isOk());

        verify(emailService, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    void demoAccountsNeverGetALink() throws Exception {
        AppUser demo = new AppUser(TestData.uniqueEmail("demo"), "Demo Person", Role.TENANT);
        demo.markAsDemo();
        userRepository.save(demo);

        forgotPassword(demo.getEmail()).andExpect(status().isOk());

        verify(emailService, never()).send(eq(demo.getEmail()), anyString(), anyString());
    }

    // --- Helpers ---

    // The token is the part after "token=" in the link inside the (fake) email
    private String tokenFromEmail() {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(emailService).send(eq(user.getEmail()), anyString(), text.capture());
        Matcher link = Pattern.compile("reset-password\\?token=([A-Za-z0-9_-]+)").matcher(text.getValue());
        assertThat(link.find()).as("the email contains a reset link").isTrue();
        return link.group(1);
    }

    private ResultActions forgotPassword(String email) throws Exception {
        return mvc.perform(post("/api/auth/forgot-password").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + email + "\"}"));
    }

    private ResultActions resetPassword(String token, String password) throws Exception {
        return mvc.perform(post("/api/auth/reset-password").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\": \"" + token + "\", \"password\": \"" + password + "\"}"));
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
