package com.opspilot.knowledge.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "knowledge_article", uniqueConstraints = {
        @UniqueConstraint(name = "uk_article_slug", columnNames = {"tenant_id", "slug"})
})
public class Article {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false, length = 120)
    private String slug;

    @Column(nullable = false, length = 240)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ArticleStatus status;

    @Column(name = "author_id", nullable = false)
    private UUID authorId;

    @Column(name = "reviewer_id")
    private UUID reviewerId;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected Article() {
    }

    public Article(UUID tenantId, String slug, String title, String body, UUID authorId) {
        this.tenantId = tenantId;
        this.slug = slug;
        this.title = title;
        this.body = body;
        this.authorId = authorId;
        this.status = ArticleStatus.DRAFT;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getSlug() {
        return slug;
    }

    public String getTitle() {
        return title;
    }

    public String getBody() {
        return body;
    }

    public ArticleStatus getStatus() {
        return status;
    }

    public UUID getAuthorId() {
        return authorId;
    }

    public UUID getReviewerId() {
        return reviewerId;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }

    public void update(String title, String body, Instant at) {
        this.title = title;
        this.body = body;
        if (this.status == ArticleStatus.PUBLISHED) {
            this.status = ArticleStatus.DRAFT;
            this.publishedAt = null;
        }
        this.updatedAt = at;
    }

    public void publish(UUID reviewerId, Instant at) {
        this.status = ArticleStatus.PUBLISHED;
        this.reviewerId = reviewerId;
        this.publishedAt = at;
        this.updatedAt = at;
    }

    public void archive(Instant at) {
        this.status = ArticleStatus.ARCHIVED;
        this.updatedAt = at;
    }
}
