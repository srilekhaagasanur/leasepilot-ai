package com.leasepilot.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.ResultActions;

import com.leasepilot.backend.model.ApprovalStatus;
import com.leasepilot.backend.model.Lease;
import com.leasepilot.backend.model.Tenancy;
import com.leasepilot.backend.model.TenantInvite;
import com.leasepilot.backend.model.Unit;
import com.leasepilot.backend.repository.AppUserRepository;
import com.leasepilot.backend.repository.LeaseClauseRepository;
import com.leasepilot.backend.repository.LeaseRepository;
import com.leasepilot.backend.repository.TenancyRepository;

// Signing up, logging in, and how a tenant gets connected to their unit.
class AccountTest extends IntegrationTest {

    @Autowired
    AppUserRepository userRepository;

    @Autowired
    TenancyRepository tenancyRepository;

    @Autowired
    LeaseRepository leaseRepository;

    @Autowired
    LeaseClauseRepository clauseRepository;

    @Test
    void ownerSignsUpAndIsLoggedIn() throws Exception {
        String email = TestData.uniqueEmail("owner");

        MockHttpSession session = (MockHttpSession) signUp("Olivia Owner", email, "correct-horse", "MANAGER")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("MANAGER"))
                .andReturn().getRequest().getSession(false);

        // The same browser session is now logged in
        mvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email));
        // The password is stored as a BCrypt hash, never as plain text
        assertThat(userRepository.findByEmail(email).orElseThrow().getPasswordHash())
                .startsWith("$2").doesNotContain("correct-horse");
    }

    @Test
    void loginChecksThePassword() throws Exception {
        String email = TestData.uniqueEmail("owner");
        signUp("Olivia Owner", email, "correct-horse", "MANAGER").andExpect(status().isOk());

        login(email, "correct-horse").andExpect(status().isOk());
        login(email.toUpperCase(), "correct-horse").andExpect(status().isOk());
        login(email, "wrong-password").andExpect(status().isUnauthorized());
        login("nobody@test.example.com", "correct-horse").andExpect(status().isUnauthorized());
    }

    @Test
    void emailCanOnlyBeUsedOnce() throws Exception {
        String email = TestData.uniqueEmail("owner");
        signUp("Olivia Owner", email, "correct-horse", "MANAGER").andExpect(status().isOk());

        signUp("Someone Else", email, "another-pass", "MANAGER").andExpect(status().isConflict());
    }

    @Test
    void passwordMustBeAtLeast8Characters() throws Exception {
        signUp("Olivia Owner", TestData.uniqueEmail("owner"), "short", "MANAGER").andExpect(status().isBadRequest());
    }

    @Test
    void tenantCantSignUpWithoutAnInvite() throws Exception {
        String email = TestData.uniqueEmail("tenant");

        signUp("Tom Tenant", email, "correct-horse", "TENANT").andExpect(status().isBadRequest());
        assertThat(userRepository.existsByEmail(email)).isFalse();
    }

    @Test
    void invitedTenantIsConnectedToTheirUnitWithALease() throws Exception {
        Unit unit = data.unitOf(data.owner());
        String email = TestData.uniqueEmail("tenant");
        TenantInvite invite = data.invite(unit, email);

        signUp("Tom Tenant", email, "correct-horse", "TENANT")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("TENANT"));

        Long tenantId = userRepository.findByEmail(email).orElseThrow().getId();
        List<Tenancy> tenancies = tenancyRepository.findByTenantId(tenantId);
        assertThat(tenancies).singleElement().satisfies(t -> {
            assertThat(t.getUnit().getId()).isEqualTo(unit.getId());
            assertThat(t.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        });
        Lease lease = leaseRepository.findFirstByUnitIdOrderByStartDateDesc(unit.getId()).orElseThrow();
        // The standard repair clauses 7.1 to 7.7, which the AI agent reads
        assertThat(clauseRepository.findByLeaseIdOrderByClauseNumber(lease.getId())).hasSize(7);
        assertThat(invite.isAccepted()).isTrue();
    }

    @Test
    void demoLoginOnlyWorksForDemoAccounts() throws Exception {
        String email = TestData.uniqueEmail("owner");
        signUp("Olivia Owner", email, "correct-horse", "MANAGER").andExpect(status().isOk());

        mvc.perform(post("/api/auth/demo-login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + email + "\"}"))
                .andExpect(status().isNotFound());
    }

    private ResultActions signUp(String fullName, String email, String password, String role) throws Exception {
        return mvc.perform(post("/api/auth/signup").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"fullName": "%s", "email": "%s", "password": "%s", "role": "%s"}
                        """.formatted(fullName, email, password, role)));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"email": "%s", "password": "%s"}
                        """.formatted(email, password)));
    }
}
