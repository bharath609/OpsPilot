package com.opspilot.knowledge.api;

import java.time.Instant;
import java.util.UUID;

public final class KnowledgeDtos {

    private KnowledgeDtos() {
    }

    public record ArticleSummary(UUID id, String slug, String title, String status,
                                 UUID authorId, String authorName, Instant publishedAt,
                                 Instant updatedAt, long version) {
    }

    public record ArticleDetail(UUID id, String slug, String title, String body, String status,
                                UUID authorId, String authorName, UUID reviewerId,
                                Instant publishedAt, Instant createdAt, Instant updatedAt,
                                long version) {
    }

    public record RevisionView(UUID id, int revisionNumber, String title, String body,
                               UUID authorId, Instant createdAt) {
    }

    public record ArticleCommand(String title, String body) {
    }
}
