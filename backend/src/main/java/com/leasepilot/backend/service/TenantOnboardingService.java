package com.leasepilot.backend.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.leasepilot.backend.model.AppUser;
import com.leasepilot.backend.model.Lease;
import com.leasepilot.backend.model.LeaseDocumentStatus;
import com.leasepilot.backend.model.LeaseClause;
import com.leasepilot.backend.model.Tenancy;
import com.leasepilot.backend.model.TenantInvite;
import com.leasepilot.backend.repository.LeaseClauseRepository;
import com.leasepilot.backend.repository.LeaseDocumentRepository;
import com.leasepilot.backend.repository.LeaseRepository;
import com.leasepilot.backend.repository.TenancyRepository;

import tools.jackson.databind.json.JsonMapper;

// Connects a tenant account to the unit the owner invited them to, and gives them a lease.
// The AI agent reads the lease to decide who is responsible for a repair, so every tenant needs one.
// If the owner uploaded and approved the tenant's real lease (LeaseDocumentService), its clauses are used;
// otherwise the tenant gets these standard repair clauses.
@Service
public class TenantOnboardingService {

    public record Clause(String number, String title, String text) {}

    public static final List<Clause> STANDARD_CLAUSES = List.of(
            new Clause("7.1", "Landlord Repair Obligations",
                "Landlord shall keep the plumbing, electrical, heating, and cooling systems and all "
                + "landlord-supplied appliances in good working order, and shall make necessary repairs "
                + "within a reasonable time after receiving notice from Tenant."),
            new Clause("7.2", "Plumbing",
                "Landlord is responsible for repairing leaks, pipes, the water heater, and fixtures that fail "
                + "from normal wear and tear. Tenant is responsible for clogs caused by improper disposal, "
                + "including grease, wipes, or hygiene products."),
            new Clause("7.3", "Tenant-Caused Damage",
                "Tenant shall pay the reasonable cost of repairing any damage beyond normal wear and tear "
                + "caused by Tenant, household members, guests, or pets."),
            new Clause("7.4", "Appliances",
                "Landlord shall repair or replace landlord-supplied appliances (refrigerator, stove, "
                + "dishwasher, washer, dryer) unless the failure results from Tenant misuse. "
                + "Tenant-owned appliances are Tenant's responsibility."),
            new Clause("7.5", "Pest Control",
                "Landlord is responsible for pest treatment, except where an infestation results from "
                + "Tenant's failure to keep the unit reasonably clean."),
            new Clause("7.6", "Emergency Repairs and Access",
                "Emergencies include no heat when the outdoor temperature is below 50°F, a major water leak, "
                + "a gas smell, an electrical hazard, or no running water. Tenant must report emergencies "
                + "immediately. Landlord will respond within 24 hours and may enter the unit without "
                + "advance notice to address an emergency."),
            new Clause("7.7", "Tenant Minor Maintenance",
                "Tenant shall replace light bulbs and smoke detector batteries, replace HVAC filters every "
                + "three months, and keep drains free of obstructions.")
    );

    private final TenancyRepository tenancyRepository;
    private final LeaseRepository leaseRepository;
    private final LeaseClauseRepository clauseRepository;
    private final LeaseDocumentRepository documentRepository;
    private final JsonMapper jsonMapper;

    public TenantOnboardingService(TenancyRepository tenancyRepository, LeaseRepository leaseRepository,
                                   LeaseClauseRepository clauseRepository, LeaseDocumentRepository documentRepository,
                                   JsonMapper jsonMapper) {
        this.tenancyRepository = tenancyRepository;
        this.leaseRepository = leaseRepository;
        this.clauseRepository = clauseRepository;
        this.documentRepository = documentRepository;
        this.jsonMapper = jsonMapper;
    }

    @Transactional
    public void connect(TenantInvite invite, AppUser tenant) {
        Tenancy tenancy = new Tenancy(tenant, invite.getUnit());
        tenancy.approve();
        tenancyRepository.save(tenancy);

        List<Clause> clauses = documentRepository
                .findFirstByInviteIdAndStatusOrderByAppliedAtDesc(invite.getId(), LeaseDocumentStatus.APPLIED)
                .map(doc -> clausesOf(doc.getClausesJson()))
                .orElse(STANDARD_CLAUSES);
        invite.accept(tenant);
        createLease(invite, clauses);
    }

    // A new lease record for the invited tenant with these clauses. When the owner uploads a lease for
    // someone who already has one, a new record is added rather than changing the old one, because
    // past AI drafts point at the old clauses. The agent always reads the tenant's newest lease.
    @Transactional
    public Lease createLease(TenantInvite invite, List<Clause> clauses) {
        Lease lease = leaseRepository.save(new Lease(invite.getUnit(), invite.getTenant(),
                invite.getLeaseStart(), invite.getLeaseEnd(), invite.getMonthlyRent()));
        clauses.forEach(c -> clauseRepository.save(new LeaseClause(lease, c.number(), c.title(), c.text())));
        return lease;
    }

    public List<Clause> clausesOf(String clausesJson) {
        return List.of(jsonMapper.readValue(clausesJson, Clause[].class));
    }

    public String toJson(List<Clause> clauses) {
        return jsonMapper.writeValueAsString(clauses);
    }
}
