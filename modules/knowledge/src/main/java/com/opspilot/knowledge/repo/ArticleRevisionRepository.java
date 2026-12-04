package com.opspilot.knowledge.repo;

import com.opspilot.knowledge.domain.ArticleRevision;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ArticleRevisionRepository extends JpaRepository<ArticleRevision, UUID> {

    List<ArticleRevision> findByTenantIdAndArticleIdOrderByRevisionNumberDesc(UUID tenantId, UUID articleId);

    long countByTenantIdAndArticleId(UUID tenantId, UUID articleId);
}
