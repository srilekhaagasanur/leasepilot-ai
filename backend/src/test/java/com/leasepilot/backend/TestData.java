package com.leasepilot.backend;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.boot.test.context.TestComponent;

import com.leasepilot.backend.model.AppUser;
import com.leasepilot.backend.model.MaintenanceRequest;
import com.leasepilot.backend.model.Property;
import com.leasepilot.backend.model.RequestStatus;
import com.leasepilot.backend.model.Role;
import com.leasepilot.backend.model.TenantInvite;
import com.leasepilot.backend.model.Unit;
import com.leasepilot.backend.repository.AppUserRepository;
import com.leasepilot.backend.repository.MaintenanceRequestRepository;
import com.leasepilot.backend.repository.PropertyRepository;
import com.leasepilot.backend.repository.TenantInviteRepository;
import com.leasepilot.backend.repository.UnitRepository;
import com.leasepilot.backend.service.TenantOnboardingService;

// Builds fresh data for a test: an owner, a building with a unit, a tenant connected to it, requests.
// Every email is unique, so tests don't depend on the demo data or on each other.
@TestComponent
public class TestData {

    private final AppUserRepository userRepository;
    private final PropertyRepository propertyRepository;
    private final UnitRepository unitRepository;
    private final TenantInviteRepository inviteRepository;
    private final MaintenanceRequestRepository requestRepository;
    private final TenantOnboardingService onboarding;

    public TestData(AppUserRepository userRepository, PropertyRepository propertyRepository,
                    UnitRepository unitRepository, TenantInviteRepository inviteRepository,
                    MaintenanceRequestRepository requestRepository, TenantOnboardingService onboarding) {
        this.userRepository = userRepository;
        this.propertyRepository = propertyRepository;
        this.unitRepository = unitRepository;
        this.inviteRepository = inviteRepository;
        this.requestRepository = requestRepository;
        this.onboarding = onboarding;
    }

    public static String uniqueEmail(String name) {
        return name + "-" + UUID.randomUUID().toString().substring(0, 8) + "@test.example.com";
    }

    public AppUser owner() {
        return userRepository.save(new AppUser(uniqueEmail("owner"), "Test Owner", Role.MANAGER));
    }

    // A building owned by `owner`, with one unit
    public Unit unitOf(AppUser owner) {
        Property property = propertyRepository.save(new Property("Test Building " + owner.getId(), "1 Test St", owner));
        return unitRepository.save(new Unit("1A", property));
    }

    // The owner adds a tenant's email to the unit (the tenant hasn't signed up yet)
    public TenantInvite invite(Unit unit, String email) {
        return inviteRepository.save(new TenantInvite(unit, "Test Tenant", email, null,
                LocalDate.now().minusMonths(1), LocalDate.now().plusMonths(11), new BigDecimal("1500.00")));
    }

    // A tenant who has signed up and is connected to the unit, with a lease
    public AppUser tenantOf(Unit unit) {
        TenantInvite invite = invite(unit, uniqueEmail("tenant"));
        AppUser tenant = userRepository.save(new AppUser(invite.getEmail(), "Test Tenant", Role.TENANT));
        onboarding.connect(invite, tenant);
        return tenant;
    }

    // A maintenance request that has already reached `status` (the AI steps aren't needed for these tests)
    public MaintenanceRequest request(Unit unit, AppUser tenant, RequestStatus status) {
        MaintenanceRequest request = new MaintenanceRequest(unit, tenant, "The kitchen sink is leaking");
        request.setAiSummary("Leaking kitchen sink");
        request.setStatus(status);
        return requestRepository.save(request);
    }

    public MaintenanceRequest save(MaintenanceRequest request) {
        return requestRepository.save(request);
    }
}
