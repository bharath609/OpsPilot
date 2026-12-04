package com.opspilot.knowledge.repo;

import com.opspilot.knowledge.domain.Article;
import com.opspilot.knowledge.domain.ArticleStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ArticleRepository extends JpaRepository<Article, UUID> {

    List<Article> findByTenantIdOrderByUpdatedAtDesc(UUID tenantId);

    List<Article> findByTenantIdAndStatusOrderByUpdatedAtDesc(UUID tenantId, ArticleStatus status);

    Optional<Article> findByTenantIdAndId(UUID tenantId, UUID id);

    boolean existsByTenantIdAndSlug(UUID tenantId, String slug);
}
