package io.ontologycatalog;

import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
class PageSearch {
  private final NamedParameterJdbcTemplate db;

  private final KnowledgeSearch unified;

  PageSearch(NamedParameterJdbcTemplate db, KnowledgeSearch unified) {
    this.unified = unified;

    this.db = db;
  }

  record Hit(
      UUID id,
      String type,
      String name,
      String propertyColumn,
      UUID ownerClass,
      UUID from,
      UUID to) {}

  @GetMapping("/api/domains/{domain}/search")
  List<Hit> search(@PathVariable String domain, @RequestParam String q) {
    List<String> terms = KnowledgeTokenizer.queryTokens(q);
    Model.require(!terms.isEmpty() && terms.size() <= 24, "请提供 1 至 24 个检索词");
    Access.me().read(domain);
    if (!Access.me().admin()) {
      return unified.search(q, "PAGES", domain, null, null, null, 0, 100).items().stream()
          .map(h -> new Hit(h.id(), h.type(), h.title(), h.column(), h.parent(), null, null))
          .toList();
    }
    Map<UUID, Hit> hits = new HashMap<>();
    List<KeywordRanker.Posting> postings =
        db.query(
            """
SELECT p.id,p.page_type,p.display_name,p.page_column,p.applies_to,p.origin,p.destination,t.field,t.term
FROM uc_knowledge_terms t JOIN uc_pages p ON t.page_ref=p.id
JOIN uc_domains d ON p.domain_id=d.id
WHERE d.domain_id=:domain AND p.state='PUBLISHED' AND t.term IN (:terms)
ORDER BY p.display_name,p.id
""",
            Map.of("domain", domain, "terms", terms),
            (r, i) -> {
              UUID id = r.getObject(1, UUID.class);
              hits.put(
                  id,
                  new Hit(
                      id,
                      r.getString(2),
                      r.getString(3),
                      r.getString(4),
                      r.getObject(5, UUID.class),
                      r.getObject(6, UUID.class),
                      r.getObject(7, UUID.class)));
              return new KeywordRanker.Posting(id, r.getString(8), r.getString(9));
            });
    return KeywordRanker.rank(postings, terms, Set.of()).stream()
        .limit(100)
        .map(rank -> hits.get(rank.recordId()))
        .toList();
  }
}
