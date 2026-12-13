package com.leasepilot.backend;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import com.leasepilot.backend.model.AppUser;
import com.leasepilot.backend.security.AppUserPrincipal;
import com.leasepilot.backend.service.EmailService;

// Base class for the automated tests. Each test:
// - starts the whole app (controllers, services, security) against the leasepilot_test database
//   (see src/test/resources/application-test.properties),
// - sends fake HTTP requests through MockMvc, exactly like the frontend would, but without a browser,
// - is rolled back when it ends (@Transactional), so tests never see each other's data.
// Emails aren't sent or printed: EmailService is replaced by a Mockito "mock" that just records
// each call, so a test can check who was emailed and what the email said.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@Import(TestData.class)
public abstract class IntegrationTest {

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected TestData data;

    @MockitoBean
    protected EmailService emailService;

    // Add to a request to send it as this user (instead of logging in first)
    protected static RequestPostProcessor as(AppUser user) {
        return user(AppUserPrincipal.of(user).withoutPassword());
    }
}
