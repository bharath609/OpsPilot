package com.opspilot.app.web;

import com.opspilot.knowledge.api.KnowledgeDtos.ArticleCommand;
import com.opspilot.knowledge.api.KnowledgeDtos.ArticleDetail;
import com.opspilot.knowledge.api.KnowledgeDtos.ArticleSummary;
import com.opspilot.knowledge.api.KnowledgeDtos.RevisionView;
import com.opspilot.knowledge.api.KnowledgeService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/knowledge")
public class KnowledgeController {

    private final KnowledgeService knowledge;

    public KnowledgeController(KnowledgeService knowledge) {
        this.knowledge = knowledge;
    }

    @GetMapping("/articles")
    public List<ArticleSummary> list(@RequestParam(defaultValue = "false") boolean includeDrafts) {
        return knowledge.list(includeDrafts);
    }

    @GetMapping("/articles/{id}")
    public ArticleDetail get(@PathVariable UUID id) {
        return knowledge.get(id);
    }

    @PostMapping("/articles")
    public ArticleDetail create(@RequestBody ArticleCommand command) {
        return knowledge.create(command);
    }

    @PutMapping("/articles/{id}")
    public ArticleDetail update(@PathVariable UUID id, @RequestBody ArticleCommand command) {
        return knowledge.update(id, command);
    }

    @PostMapping("/articles/{id}/publish")
    public ArticleDetail publish(@PathVariable UUID id) {
        return knowledge.publish(id);
    }

    @PostMapping("/articles/{id}/archive")
    public ArticleDetail archive(@PathVariable UUID id) {
        return knowledge.archive(id);
    }

    @GetMapping("/articles/{id}/revisions")
    public List<RevisionView> revisions(@PathVariable UUID id) {
        return knowledge.revisions(id);
    }
}
