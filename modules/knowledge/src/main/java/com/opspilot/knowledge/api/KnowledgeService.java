package com.opspilot.knowledge.api;

import com.opspilot.audit.api.AuditService;
import com.opspilot.common.error.ApiException;
import com.opspilot.common.outbox.OutboxService;
import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import com.opspilot.identity.api.IdentityApi;
import com.opspilot.knowledge.api.KnowledgeDtos.ArticleCommand;
import com.opspilot.knowledge.api.KnowledgeDtos.ArticleDetail;
import com.opspilot.knowledge.api.KnowledgeDtos.ArticleSummary;
import com.opspilot.knowledge.api.KnowledgeDtos.RevisionView;
import com.opspilot.knowledge.domain.Article;
import com.opspilot.knowledge.domain.ArticleRevision;
import com.opspilot.knowledge.domain.ArticleStatus;
import com.opspilot.knowledge.repo.ArticleRepository;
import com.opspilot.knowledge.repo.ArticleRevisionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
@Transactional
public class KnowledgeService {

    private final ArticleRepository articles;
    private final ArticleRevisionRepository revisions;
    private final IdentityApi identity;
    private final AuditService audit;
    private final OutboxService outbox;
    private final Clock clock;

    public KnowledgeService(ArticleRepository articles, ArticleRevisionRepository revisions,
                            IdentityApi identity, AuditService audit, OutboxService outbox, Clock clock) {
        this.articles = articles;
        this.revisions = revisions;
        this.identity = identity;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<ArticleSummary> list(boolean includeDrafts) {
        UUID tenantId = TenantContext.require();
        CurrentUser user = CurrentUserContext.require();
        boolean internal = user.isAdmin() || user.hasAnyRole("AGENT", "LEAD", "APPROVER");
        List<Article> rows = (includeDrafts && internal)
                ? articles.findByTenantIdOrderByUpdatedAtDesc(tenantId)
                : articles.findByTenantIdAndStatusOrderByUpdatedAtDesc(tenantId, ArticleStatus.PUBLISHED);
        Map<UUID, String> names = userNames(tenantId);
        return rows.stream().map(article -> new ArticleSummary(article.getId(), article.getSlug(),
                article.getTitle(), article.getStatus().name(), article.getAuthorId(),
                names.getOrDefault(article.getAuthorId(), "Unknown"), article.getPublishedAt(),
                article.getUpdatedAt(), article.getVersion())).toList();
    }

    @Transactional(readOnly = true)
    public ArticleDetail get(UUID articleId) {
        UUID tenantId = TenantContext.require();
        Article article = require(tenantId, articleId);
        CurrentUser user = CurrentUserContext.require();
        boolean internal = user.isAdmin() || user.hasAnyRole("AGENT", "LEAD", "APPROVER");
        if (!internal && article.getStatus() != ArticleStatus.PUBLISHED) {
            throw ApiException.notFound("Article not found");
        }
        Map<UUID, String> names = userNames(tenantId);
        return detail(article, names);
    }

    @Transactional(readOnly = true)
    public List<RevisionView> revisions(UUID articleId) {
        UUID tenantId = TenantContext.require();
        require(tenantId, articleId);
        return revisions.findByTenantIdAndArticleIdOrderByRevisionNumberDesc(tenantId, articleId).stream()
                .map(revision -> new RevisionView(revision.getId(), revision.getRevisionNumber(),
                        revision.getTitle(), revision.getBody(), revision.getAuthorId(),
                        revision.getCreatedAt()))
                .toList();
    }

    public ArticleDetail create(ArticleCommand command) {
        CurrentUser user = CurrentUserContext.require();
        UUID tenantId = TenantContext.require();
        if (!user.hasPermission("knowledge:write")) {
            throw ApiException.forbidden("You are not allowed to author knowledge articles");
        }
        String title = requireText(command.title(), "title", 5, 240);
        String body = requireText(command.body(), "body", 10, 50000);
        String slug = uniqueSlug(tenantId, title);
        Article article = articles.save(new Article(tenantId, slug, title, body, user.id()));
        audit.record("article.created", "ARTICLE", article.getId(), "Article created: " + title);
        return detail(article, userNames(tenantId));
    }

    public ArticleDetail update(UUID articleId, ArticleCommand command) {
        UUID tenantId = TenantContext.require();
        CurrentUser user = CurrentUserContext.require();
        if (!user.hasPermission("knowledge:write")) {
            throw ApiException.forbidden("You are not allowed to edit knowledge articles");
        }
        Article article = require(tenantId, articleId);
        article.update(requireText(command.title(), "title", 5, 240),
                requireText(command.body(), "body", 10, 50000), Instant.now(clock));
        audit.record("article.updated", "ARTICLE", article.getId(),
                "Article updated: " + article.getTitle());
        return detail(article, userNames(tenantId));
    }

    public ArticleDetail publish(UUID articleId) {
        UUID tenantId = TenantContext.require();
        CurrentUser user = CurrentUserContext.require();
        if (!user.hasPermission("knowledge:publish")) {
            throw ApiException.forbidden("You are not allowed to publish knowledge articles");
        }
        Article article = require(tenantId, articleId);
        Instant now = Instant.now(clock);
        int revisionNumber = (int) revisions.countByTenantIdAndArticleId(tenantId, articleId) + 1;
        revisions.save(new ArticleRevision(tenantId, articleId, revisionNumber, article.getTitle(),
                article.getBody(), article.getAuthorId(), now));
        article.publish(user.id(), now);
        audit.record("article.published", "ARTICLE", article.getId(),
                "Article published: " + article.getTitle());
        outbox.publish("article.published", "ARTICLE", article.getId(), Map.of(
                "articleId", article.getId().toString(),
                "slug", article.getSlug(),
                "revision", revisionNumber));
        return detail(article, userNames(tenantId));
    }

    public ArticleDetail archive(UUID articleId) {
        UUID tenantId = TenantContext.require();
        CurrentUser user = CurrentUserContext.require();
        if (!user.hasPermission("knowledge:publish")) {
            throw ApiException.forbidden("You are not allowed to archive knowledge articles");
        }
        Article article = require(tenantId, articleId);
        article.archive(Instant.now(clock));
        audit.record("article.archived", "ARTICLE", article.getId(),
                "Article archived: " + article.getTitle());
        return detail(article, userNames(tenantId));
    }

    private Article require(UUID tenantId, UUID articleId) {
        return articles.findByTenantIdAndId(tenantId, articleId)
                .orElseThrow(() -> ApiException.notFound("Article not found"));
    }

    private ArticleDetail detail(Article article, Map<UUID, String> names) {
        return new ArticleDetail(article.getId(), article.getSlug(), article.getTitle(), article.getBody(),
                article.getStatus().name(), article.getAuthorId(),
                names.getOrDefault(article.getAuthorId(), "Unknown"), article.getReviewerId(),
                article.getPublishedAt(), article.getCreatedAt(), article.getUpdatedAt(),
                article.getVersion());
    }

    private Map<UUID, String> userNames(UUID tenantId) {
        java.util.HashMap<UUID, String> names = new java.util.HashMap<>();
        identity.listUsers(tenantId).forEach(user -> names.put(user.id(), user.displayName()));
        return names;
    }

    private String uniqueSlug(UUID tenantId, String title) {
        String base = Normalizer.normalize(title.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        if (base.length() > 100) {
            base = base.substring(0, 100);
        }
        if (base.isBlank()) {
            base = "article";
        }
        String slug = base;
        int suffix = 2;
        while (articles.existsByTenantIdAndSlug(tenantId, slug)) {
            slug = base + "-" + suffix++;
        }
        return slug;
    }

    private String requireText(String value, String field, int min, int max) {
        if (value == null || value.trim().length() < min) {
            throw ApiException.badRequest(field + " must be at least " + min + " characters");
        }
        String clean = value.trim();
        if (clean.length() > max) {
            throw ApiException.badRequest(field + " must be at most " + max + " characters");
        }
        return clean;
    }
}
