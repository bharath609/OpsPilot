package com.opspilot.app.maintenance;

import com.opspilot.common.idempotency.IdempotencyRepository;
import com.opspilot.common.outbox.OutboxRepository;
import com.opspilot.common.scheduler.SchedulerLeaseService;
import com.opspilot.identity.repo.MfaChallengeRepository;
import com.opspilot.identity.repo.OidcExchangeCodeRepository;
import com.opspilot.identity.repo.OidcLoginStateRepository;
import com.opspilot.identity.repo.RefreshTokenRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Bounded retention for rows that are only useful for replay protection,
 * idempotency, or diagnostics. Runs under a database lease so replicas do not
 * duplicate the work.
 */
@Component
public class RetentionCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(RetentionCleanupJob.class);

    private final RefreshTokenRepository refreshTokens;
    private final IdempotencyRepository idempotency;
    private final MfaChallengeRepository mfaChallenges;
    private final OidcLoginStateRepository oidcStates;
    private final OidcExchangeCodeRepository oidcExchangeCodes;
    private final OutboxRepository outbox;
    private final SchedulerLeaseService leases;
    private final MeterRegistry meterRegistry;
    private final Clock clock;
    private final Duration refreshTokenRetention;
    private final Duration idempotencyRetention;
    private final Duration mfaChallengeRetention;
    private final Duration outboxRetention;

    public RetentionCleanupJob(RefreshTokenRepository refreshTokens,
                               IdempotencyRepository idempotency,
                               MfaChallengeRepository mfaChallenges,
                               OidcLoginStateRepository oidcStates,
                               OidcExchangeCodeRepository oidcExchangeCodes,
                               OutboxRepository outbox,
                               SchedulerLeaseService leases,
                               MeterRegistry meterRegistry,
                               Clock clock,
                               @Value("${opspilot.retention.refresh-token:P30D}") Duration refreshTokenRetention,
                               @Value("${opspilot.retention.idempotency:PT24H}") Duration idempotencyRetention,
                               @Value("${opspilot.retention.mfa-challenge:P1D}") Duration mfaChallengeRetention,
                               @Value("${opspilot.retention.outbox:P30D}") Duration outboxRetention) {
        this.refreshTokens = refreshTokens;
        this.idempotency = idempotency;
        this.mfaChallenges = mfaChallenges;
        this.oidcStates = oidcStates;
        this.oidcExchangeCodes = oidcExchangeCodes;
        this.outbox = outbox;
        this.leases = leases;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
        this.refreshTokenRetention = refreshTokenRetention;
        this.idempotencyRetention = idempotencyRetention;
        this.mfaChallengeRetention = mfaChallengeRetention;
        this.outboxRetention = outboxRetention;
    }

    @Scheduled(fixedDelayString = "${opspilot.retention.interval-ms:3600000}",
            initialDelayString = "${opspilot.retention.initial-delay-ms:60000}")
    @Transactional
    public void cleanup() {
        if (!leases.tryAcquire("retention-cleanup", Duration.ofMinutes(10))) {
            return;
        }
        Instant now = clock.instant();
        int tokens = refreshTokens.deleteExpiredOrRevokedBefore(now.minus(refreshTokenRetention));
        int idempotencyRows = idempotency.deleteCreatedBefore(now.minus(idempotencyRetention));
        int challengeRows = mfaChallenges.deleteExpiredBefore(now.minus(mfaChallengeRetention));
        int oidcStateRows = oidcStates.deleteExpiredBefore(now);
        int oidcExchangeRows = oidcExchangeCodes.deleteExpiredBefore(now);
        int outboxRows = outbox.deletePublishedBefore(now.minus(outboxRetention));
        count("refresh_token", tokens);
        count("idempotency_record", idempotencyRows);
        count("mfa_challenge", challengeRows);
        count("oidc_login_state", oidcStateRows);
        count("oidc_exchange_code", oidcExchangeRows);
        count("outbox_event", outboxRows);
        if (tokens + idempotencyRows + challengeRows + oidcStateRows + oidcExchangeRows
                + outboxRows > 0) {
            log.info("Retention cleanup removed {} refresh tokens, {} idempotency rows, "
                            + "{} MFA challenges, {} OIDC states, {} OIDC exchange codes, "
                            + "and {} published outbox rows",
                    tokens, idempotencyRows, challengeRows, oidcStateRows, oidcExchangeRows,
                    outboxRows);
        }
    }

    private void count(String type, int amount) {
        if (amount > 0) {
            meterRegistry.counter("opspilot.retention.deleted", "type", type).increment(amount);
        }
    }
}
