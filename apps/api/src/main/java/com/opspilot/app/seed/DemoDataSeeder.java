package com.opspilot.app.seed;

import com.opspilot.assets.api.AssetDtos.AssetCommand;
import com.opspilot.assets.api.AssetDtos.AssetView;
import com.opspilot.assets.api.AssetDtos.ChangeView;
import com.opspilot.assets.api.AssetDtos.CreateChangeCommand;
import com.opspilot.assets.api.AssetDtos.DecisionCommand;
import com.opspilot.assets.api.AssetDtos.ModelView;
import com.opspilot.assets.api.AssetService;
import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import com.opspilot.identity.api.IdentityApi;
import com.opspilot.identity.api.IdentityService;
import com.opspilot.identity.api.Permissions;
import com.opspilot.knowledge.api.KnowledgeDtos.ArticleCommand;
import com.opspilot.knowledge.api.KnowledgeDtos.ArticleDetail;
import com.opspilot.knowledge.api.KnowledgeService;
import com.opspilot.organization.api.OrganizationApi;
import com.opspilot.sla.api.SlaService;
import com.opspilot.ticketing.api.TicketingDtos.AssignCommand;
import com.opspilot.ticketing.api.TicketingDtos.CatalogItemView;
import com.opspilot.ticketing.api.TicketingDtos.CommentCommand;
import com.opspilot.ticketing.api.TicketingDtos.CreateTicketCommand;
import com.opspilot.ticketing.api.TicketingDtos.TicketDetail;
import com.opspilot.ticketing.api.TicketingDtos.TransitionCommand;
import com.opspilot.ticketing.api.TicketService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Idempotent portfolio demo data. Creates two tenants so tenant isolation is
 * visible, a full role set, SLA policies, tickets, assets, changes, and
 * knowledge. Runs through the same module APIs as the HTTP layer.
 */
@Component
@Order(20)
public class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);
    private static final String PASSWORD = "Passw0rd!";

    private final OrganizationApi organization;
    private final IdentityApi identity;
    private final IdentityService identityService;
    private final SlaService sla;
    private final TicketService tickets;
    private final AssetService assets;
    private final KnowledgeService knowledge;
    private final Clock clock;
    private final boolean enabled;

    public DemoDataSeeder(OrganizationApi organization, IdentityApi identity,
                          IdentityService identityService, SlaService sla, TicketService tickets,
                          AssetService assets, KnowledgeService knowledge, Clock clock,
                          @Value("${opspilot.seed.enabled:true}") boolean enabled) {
        this.organization = organization;
        this.identity = identity;
        this.identityService = identityService;
        this.sla = sla;
        this.tickets = tickets;
        this.assets = assets;
        this.knowledge = knowledge;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            log.info("Demo seed disabled");
            return;
        }
        if (tenantExists("acme")) {
            log.info("Demo data already present; seed skipped");
            return;
        }
        try {
            seed();
            log.info("OpsPilot demo data seeded");
        } catch (RuntimeException ex) {
            log.error("Demo seed failed", ex);
            throw ex;
        }
    }

    private void seed() {
        identityService.ensureRole("EMPLOYEE", "Employee");
        identityService.ensureRole("AGENT", "Service Desk Agent");
        identityService.ensureRole("LEAD", "Team Lead");
        identityService.ensureRole("APPROVER", "CAB Approver");
        identityService.ensureRole("ADMIN", "Tenant Administrator");

        OrganizationApi.TenantView acme = organization.createTenant("acme", "Acme Corporation", "ENTERPRISE");
        OrganizationApi.TenantView globex = organization.createTenant("globex", "Globex Industries", "BUSINESS");

        IdentityApi.UserView admin = user(acme, "admin@acme.test", "Avery Admin", "ADMIN");
        IdentityApi.UserView lead = user(acme, "lead@acme.test", "Lena Lead", "LEAD");
        IdentityApi.UserView agent = user(acme, "agent@acme.test", "Sam Support", "AGENT");
        IdentityApi.UserView agent2 = user(acme, "agent2@acme.test", "Riya Rao", "AGENT");
        IdentityApi.UserView employee = user(acme, "employee@acme.test", "Ethan Employee", "EMPLOYEE");
        IdentityApi.UserView employee2 = user(acme, "employee2@acme.test", "Maya Chen", "EMPLOYEE");
        IdentityApi.UserView approver = user(acme, "approver@acme.test", "Priya Approver", "APPROVER");

        IdentityApi.UserView globexAdmin = user(globex, "admin@globex.test", "Gus Admin", "ADMIN");
        IdentityApi.UserView globexEmployee = user(globex, "employee@globex.test", "Gina Employee", "EMPLOYEE");

        OrganizationApi.TeamView serviceDesk = organization.createTeam(acme.id(), "Service Desk", lead.id());
        organization.addMember(acme.id(), serviceDesk.id(), lead.id());
        organization.addMember(acme.id(), serviceDesk.id(), agent.id());

        OrganizationApi.TeamView platform = organization.createTeam(acme.id(), "Platform Engineering", lead.id());
        organization.addMember(acme.id(), platform.id(), lead.id());
        organization.addMember(acme.id(), platform.id(), agent2.id());

        OrganizationApi.TeamView globexDesk = organization.createTeam(globex.id(), "Globex IT", globexAdmin.id());
        organization.addMember(globex.id(), globexDesk.id(), globexAdmin.id());

        SlaService.CalendarView acmeCalendar = sla.createCalendar(acme.id(), "Acme Business Hours", "UTC",
                "09:00", "17:00", "MONDAY,TUESDAY,WEDNESDAY,THURSDAY,FRIDAY");
        SlaService.CalendarView globexCalendar = sla.createCalendar(globex.id(), "Globex Business Hours", "UTC",
                "08:30", "17:30", "MONDAY,TUESDAY,WEDNESDAY,THURSDAY,FRIDAY");
        seedPolicies(acme.id(), acmeCalendar.id());
        seedPolicies(globex.id(), globexCalendar.id());

        CatalogItemView laptop = callAs(acme.id(), admin, () -> tickets.createCatalogItem("LAPTOP",
                "Standard managed laptop", "A managed Windows or macOS laptop with standard image.",
                "Hardware"));
        CatalogItemView monitor = callAs(acme.id(), admin, () -> tickets.createCatalogItem("MONITOR",
                "Additional monitor", "27-inch QHD monitor with docking station.", "Hardware"));
        CatalogItemView access = callAs(acme.id(), admin, () -> tickets.createCatalogItem("ACCESS",
                "Application access", "Request access to an approved business application.", "Access"));
        CatalogItemView software = callAs(acme.id(), admin, () -> tickets.createCatalogItem("SOFTWARE",
                "Software installation", "Install approved software from the managed catalogue.",
                "Software"));
        callAs(acme.id(), admin, () -> tickets.createCatalogItem("VPN",
                "Remote VPN access", "Provision remote access for an approved device.", "Access"));

        // Two intentionally breached SLAs give the dashboard real breach evidence.
        TicketDetail vpn = createTicket(acme, employee, "VPN disconnects every few minutes",
                "Remote VPN drops repeatedly during the morning stand-up. Affects all client calls.",
                "HIGH", "HIGH", null);
        assign(acme, lead, vpn, agent, serviceDesk);
        transition(acme, agent, vpn, "IN_PROGRESS", "Started packet capture");
        comment(acme, agent, vpn, "I can reproduce the drop on the London gateway. Capturing logs.",
                "REQUESTER");
        comment(acme, agent, vpn, "Packet loss correlates with the new firmware; vendor case opened.",
                "INTERNAL");

        TicketDetail mail = createTicket(acme, employee2, "Email delivery delays across sales",
                "Outbound mail to external recipients is delayed by 20-40 minutes for the sales team.",
                "HIGH", "HIGH", null);
        assign(acme, lead, mail, agent2, platform);
        transition(acme, agent2, mail, "IN_PROGRESS", "Checking transport queue");
        callAs(acme.id(), lead, () -> tickets.raiseMajorIncident(mail.id()));
        comment(acme, agent2, mail, "Transport queue is backed up; failing over to secondary relay.",
                "REQUESTER");

        sla.evaluate(Instant.now(clock).plus(Duration.ofDays(4)));

        TicketDetail drive = createTicket(acme, employee2, "Cannot access finance shared drive",
                "Access denied when opening the Finance 2026 share after the permissions migration.",
                "HIGH", "MEDIUM", null);
        assign(acme, lead, drive, agent, serviceDesk);
        transition(acme, agent, drive, "IN_PROGRESS", "Reviewing group membership");
        comment(acme, employee2, drive, "Still blocked after a reboot, thank you for looking.",
                "REQUESTER");

        createTicket(acme, employee2, "Additional monitor for design reviews",
                "Please provide a second 27-inch monitor for design reviews and side-by-side QA.",
                "LOW", "MEDIUM", monitor.id());

        TicketDetail payroll = createTicket(acme, employee, "Password reset for payroll portal",
                "Locked out of the payroll portal after a password change.", "LOW", "LOW", null);
        assign(acme, lead, payroll, agent, serviceDesk);
        transition(acme, agent, payroll, "IN_PROGRESS", "Identity verification complete");
        transition(acme, agent, payroll, "RESOLVED", "Password reset and MFA re-enrolled");
        transition(acme, agent, payroll, "CLOSED", "Confirmed by requester");
        comment(acme, agent, payroll, "Password reset complete. Please sign in and confirm.",
                "REQUESTER");

        TicketDetail outlook = createTicket(acme, employee2, "Outlook crashes on startup",
                "Outlook closes immediately after the latest update on Windows 11.", "MEDIUM", "HIGH", null);
        transition(acme, agent, outlook, "TRIAGED", "Reproduced on two managed devices");
        comment(acme, agent, outlook, "Investigating the add-in compatibility matrix.", "INTERNAL");

        createTicket(acme, employee, "Guest Wi-Fi certificate error",
                "Guest network shows a certificate warning on personal devices.", "LOW", "HIGH", null);

        TicketDetail salesforce = createTicket(acme, employee2, "Salesforce access for new starter",
                "New account executive needs Salesforce Sales Cloud access before Monday.",
                "MEDIUM", "MEDIUM", access.id());
        assign(acme, lead, salesforce, agent2, platform);
        comment(acme, employee2, salesforce, "Start date is Monday, thank you.", "REQUESTER");

        TicketDetail printer = createTicket(acme, employee, "Printer on the third floor is offline",
                "The shared printer on floor 3 is not responding to print jobs.", "LOW", "LOW", null);
        assign(acme, lead, printer, agent, serviceDesk);
        transition(acme, agent, printer, "IN_PROGRESS", "Checking print server queue");
        transition(acme, agent, printer, "RESOLVED", "Print spooler restarted");
        comment(acme, agent, printer, "Spooler restarted and test page printed.", "REQUESTER");

        createTicket(acme, employee, "Install Tableau Desktop",
                "Please install Tableau Desktop 2025.2 for the analytics team.", "LOW", "MEDIUM",
                software.id());

        TicketDetail mailbox = createTicket(acme, employee2, "Shared mailbox permissions",
                "Need send-as permission on the partnerships shared mailbox.", "LOW", "LOW", null);
        assign(acme, lead, mailbox, agent2, platform);
        transition(acme, agent2, mailbox, "IN_PROGRESS", "Verifying manager approval");
        transition(acme, agent2, mailbox, "RESOLVED", "Send-as permission applied");
        transition(acme, agent2, mailbox, "CLOSED", "Requester confirmed");
        comment(acme, agent2, mailbox, "Send-as permission is active. Restart Outlook to refresh.",
                "REQUESTER");

        TicketDetail laptopTicket = createTicket(acme, employee, "Laptop slow after OS update",
                "Startup and Teams are noticeably slow since the latest OS update.", "MEDIUM", "MEDIUM", null);
        assign(acme, lead, laptopTicket, agent, serviceDesk);
        transition(acme, agent, laptopTicket, "IN_PROGRESS", "Collecting performance traces");
        transition(acme, agent, laptopTicket, "PENDING_REQUESTER", "Awaiting disk usage confirmation");

        seedAssets(acme, admin, agent, agent2, employee);
        seedChanges(acme, agent, approver);
        seedKnowledge(acme, agent, lead);

        TicketDetail globexTicket = createTicket(globex, globexEmployee,
                "Cannot sign in to the expense portal",
                "Expense portal rejects credentials after the Globex directory migration.",
                "MEDIUM", "MEDIUM", null);
        log.info("Globex demo ticket {} created for isolation tests", globexTicket.number());

        log.info("Seeded acme admin={} employee={} tickets=13 assets=8 changes=3 articles=3",
                admin.email(), employee.email());
        log.info("Demo password for all accounts: {}", PASSWORD);
    }

    private void seedPolicies(UUID tenantId, UUID calendarId) {
        sla.createPolicy(tenantId, "P1 - Critical", "ANY", "P1", 15, 240, calendarId);
        sla.createPolicy(tenantId, "P2 - High", "ANY", "P2", 30, 480, calendarId);
        sla.createPolicy(tenantId, "P3 - Medium", "ANY", "P3", 60, 1440, calendarId);
        sla.createPolicy(tenantId, "P4 - Low", "ANY", "P4", 120, 2880, calendarId);
    }

    private void seedAssets(OrganizationApi.TenantView tenant, IdentityApi.UserView admin,
                            IdentityApi.UserView agent, IdentityApi.UserView agent2,
                            IdentityApi.UserView employee) {
        callAs(tenant.id(), admin, () -> {
            ModelView dell = assets.createModel("Latitude 7440", "Dell", "Laptop");
            ModelView mac = assets.createModel("MacBook Pro 14", "Apple", "Laptop");
            ModelView thinkpad = assets.createModel("ThinkPad X1 Carbon", "Lenovo", "Laptop");
            ModelView switchModel = assets.createModel("Catalyst 9200", "Cisco", "Network");
            ModelView salesforceModel = assets.createModel("Sales Cloud", "Salesforce", "SaaS");

            assets.createAsset(new AssetCommand("ACME-LT-001", "Dell Latitude - Riya", dell.id(),
                    "IN_USE", agent2.id(), "Bengaluru HQ / 3F", LocalDate.now().minusMonths(8)));
            assets.createAsset(new AssetCommand("ACME-LT-002", "MacBook Pro - Sam", mac.id(),
                    "IN_USE", agent.id(), "London Office / 2F", LocalDate.now().minusMonths(5)));
            assets.createAsset(new AssetCommand("ACME-LT-003", "ThinkPad - Maya", thinkpad.id(),
                    "IN_USE", employee.id(), "Remote / Berlin", LocalDate.now().minusMonths(2)));
            assets.createAsset(new AssetCommand("ACME-LT-004", "Dell Latitude - spare pool", dell.id(),
                    "IN_STOCK", null, "Bengaluru HQ / Store", LocalDate.now().minusMonths(1)));
            assets.createAsset(new AssetCommand("ACME-NET-001", "Core switch - 3F", switchModel.id(),
                    "IN_USE", null, "Bengaluru HQ / IDF-3", LocalDate.now().minusYears(2)));
            assets.createAsset(new AssetCommand("ACME-NET-002", "Core switch - 2F", switchModel.id(),
                    "IN_REPAIR", null, "Bengaluru HQ / IDF-2", LocalDate.now().minusYears(3)));
            assets.createAsset(new AssetCommand("ACME-SAAS-001", "Salesforce Sales Cloud", salesforceModel.id(),
                    "IN_USE", null, "Cloud", LocalDate.now().minusYears(1)));
            assets.createAsset(new AssetCommand("ACME-LT-005", "MacBook Pro - retired", mac.id(),
                    "RETIRED", null, "Bengaluru HQ / Store", LocalDate.now().minusYears(4)));
            return null;
        });
    }

    private void seedChanges(OrganizationApi.TenantView tenant, IdentityApi.UserView agent,
                             IdentityApi.UserView approver) {
        Instant now = Instant.now(clock);
        ChangeView firmware = callAs(tenant.id(), agent, () -> assets.createChange(new CreateChangeCommand(
                "Upgrade VPN gateway firmware",
                "Upgrade the London VPN gateway to the vendor-recommended firmware to resolve packet loss.",
                "HIGH", now.plus(Duration.ofDays(2)), now.plus(Duration.ofDays(2)).plus(Duration.ofHours(4)),
                "Drain gateway members one at a time, upgrade, validate tunnels, then restore traffic.",
                "Reapply the previous firmware image and restore the saved gateway configuration.",
                List.of(approver.id()))));
        log.info("Seeded submitted change {}", firmware.number());

        ChangeView certs = callAs(tenant.id(), agent, () -> assets.createChange(new CreateChangeCommand(
                "Rotate SSO signing certificates",
                "Rotate the SAML signing certificate before the current certificate expires.",
                "MEDIUM", now.plus(Duration.ofDays(5)), now.plus(Duration.ofDays(5)).plus(Duration.ofHours(2)),
                "Publish new metadata to all relying parties, then activate the new certificate.",
                "Reactivate the previous certificate, which remains valid for 30 days.",
                List.of(approver.id()))));
        ChangeView approved = callAs(tenant.id(), approver, () -> assets.decide(certs.id(),
                new DecisionCommand("APPROVED", "Rollback plan validated by the identity team")));
        log.info("Seeded approved change {}", approved.number());
    }

    private void seedKnowledge(OrganizationApi.TenantView tenant, IdentityApi.UserView agent,
                               IdentityApi.UserView lead) {
        ArticleDetail vpn = callAs(tenant.id(), agent, () -> knowledge.create(new ArticleCommand(
                "Resolving VPN disconnects on managed laptops",
                "## Symptoms\nVPN tunnels drop every few minutes on managed Windows laptops.\n\n"
                        + "## Resolution\n1. Confirm the client version is 7.4 or later.\n"
                        + "2. Remove stale split-tunnel routes.\n3. Reconnect and validate the gateway log.\n\n"
                        + "## Escalation\nIf packet loss continues, open a P1 and attach the client diagnostics.")));
        callAs(tenant.id(), lead, () -> knowledge.publish(vpn.id()));

        ArticleDetail access = callAs(tenant.id(), agent, () -> knowledge.create(new ArticleCommand(
                "Requesting application access",
                "## Overview\nAll application access requests are raised through the service catalogue.\n\n"
                        + "## Steps\n1. Open the catalogue and choose Application access.\n"
                        + "2. Provide the business justification and manager approval.\n"
                        + "3. The identity team provisions access within one business day.")));
        callAs(tenant.id(), lead, () -> knowledge.publish(access.id()));

        callAs(tenant.id(), agent, () -> knowledge.create(new ArticleCommand(
                "Draft: mail relay failover runbook",
                "Internal draft covering the secondary relay failover procedure. Not yet reviewed.")));
    }

    private TicketDetail createTicket(OrganizationApi.TenantView tenant, IdentityApi.UserView requester,
                                      String summary, String description, String impact, String urgency,
                                      UUID catalogItemId) {
        return callAs(tenant.id(), requester, () -> tickets.create(new CreateTicketCommand(
                catalogItemId == null ? "INCIDENT" : "SERVICE_REQUEST", summary, description,
                impact, urgency, catalogItemId, false)));
    }

    private void assign(OrganizationApi.TenantView tenant, IdentityApi.UserView actor, TicketDetail ticket,
                        IdentityApi.UserView assignee, OrganizationApi.TeamView team) {
        callAs(tenant.id(), actor, () -> tickets.assign(ticket.id(),
                new AssignCommand(assignee.id(), team.id(), null)));
    }

    private void transition(OrganizationApi.TenantView tenant, IdentityApi.UserView actor,
                            TicketDetail ticket, String status, String note) {
        callAs(tenant.id(), actor, () -> tickets.transition(ticket.id(),
                new TransitionCommand(status, note, null)));
    }

    private void comment(OrganizationApi.TenantView tenant, IdentityApi.UserView actor,
                         TicketDetail ticket, String body, String visibility) {
        callAs(tenant.id(), actor, () -> tickets.comment(ticket.id(),
                new CommentCommand(body, visibility)));
    }

    private IdentityApi.UserView user(OrganizationApi.TenantView tenant, String email, String displayName,
                                      String... roles) {
        return identity.createUser(tenant.id(), email, displayName, PASSWORD, Set.of(roles));
    }

    private void runAs(UUID tenantId, IdentityApi.UserView user, Runnable action) {
        callAs(tenantId, user, () -> {
            action.run();
            return null;
        });
    }

    private <T> T callAs(UUID tenantId, IdentityApi.UserView user, Supplier<T> action) {
        TenantContext.set(tenantId);
        CurrentUserContext.set(new CurrentUser(user.id(), tenantId, user.email(), user.displayName(),
                user.roles(), Permissions.forRoles(user.roles())));
        try {
            return action.get();
        } finally {
            CurrentUserContext.clear();
            TenantContext.clear();
        }
    }

    private boolean tenantExists(String slug) {
        try {
            organization.requireTenantBySlug(slug);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }
}
