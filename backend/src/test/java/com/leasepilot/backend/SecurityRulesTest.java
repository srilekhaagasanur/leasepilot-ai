package com.leasepilot.backend;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.leasepilot.backend.model.AppUser;
import com.leasepilot.backend.model.TenantInvite;
import com.leasepilot.backend.model.Unit;

// Who can call what: logged-out visitors, tenants, owners, and one owner vs. another.
class SecurityRulesTest extends IntegrationTest {

    @Test
    void healthCheckIsPublic() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk());
    }

    @Test
    void loggedOutVisitorsGet401() throws Exception {
        mvc.perform(get("/api/manager/work-orders")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/manager/properties")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/tenant/requests")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void tenantsCantUseOwnerPages() throws Exception {
        AppUser tenant = data.tenantOf(data.unitOf(data.owner()));

        mvc.perform(get("/api/manager/work-orders").with(as(tenant))).andExpect(status().isForbidden());
        mvc.perform(get("/api/manager/drafts").with(as(tenant))).andExpect(status().isForbidden());
        mvc.perform(get("/api/manager/properties").with(as(tenant))).andExpect(status().isForbidden());
    }

    @Test
    void ownersCantUseTenantPages() throws Exception {
        AppUser owner = data.owner();

        mvc.perform(get("/api/tenant/requests").with(as(owner))).andExpect(status().isForbidden());
    }

    @Test
    void changesWithoutACsrfTokenAreRefused() throws Exception {
        AppUser owner = data.owner();
        String body = "{\"name\": \"Sneaky Towers\", \"address\": \"1 Evil Rd\"}";

        mvc.perform(post("/api/manager/properties").with(as(owner))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/manager/properties").with(as(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    @Test
    void ownersOnlySeeTheirOwnProperties() throws Exception {
        AppUser owner = data.owner();
        AppUser otherOwner = data.owner();
        data.unitOf(owner);
        data.unitOf(otherOwner);

        mvc.perform(get("/api/manager/properties").with(as(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name").value(hasItem("Test Building " + owner.getId())))
                .andExpect(jsonPath("$[*].name").value(not(hasItem("Test Building " + otherOwner.getId()))));
    }

    @Test
    void ownersCantChangeAnotherOwnersBuilding() throws Exception {
        AppUser owner = data.owner();
        Unit otherOwnersUnit = data.unitOf(data.owner());
        TenantInvite otherOwnersInvite = data.invite(otherOwnersUnit, TestData.uniqueEmail("tenant"));

        mvc.perform(post("/api/manager/properties/{id}/units", otherOwnersUnit.getProperty().getId())
                        .with(as(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"unitNumber\": \"9Z\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/manager/units/{id}/tenants", otherOwnersUnit.getId())
                        .with(as(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"fullName": "Intruder", "email": "intruder@test.example.com",
                                 "leaseStart": "2027-01-01", "leaseEnd": "2027-12-31", "monthlyRent": 1000}
                                """))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/manager/invites/{id}", otherOwnersInvite.getId()).with(as(owner)).with(csrf()))
                .andExpect(status().isNotFound());
    }
}
