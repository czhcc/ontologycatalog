package io.ontologycatalog;

// Adapted from Unity Catalog ontology (Apache-2.0). Index published PG assets and API names.
import java.util.*;
import org.hibernate.Session;
import org.springframework.stereotype.Component;

@Component
public class KnowledgeIndexRepository {
  /** Writes a page's searchable content, on publication. */
  public void indexPage(
      Session session,
      PageDAO page,
      List<PageAssetLinkDAO> links,
      Map<UUID, String> assetNames,
      String apiName,
      List<String> synonyms) {
    UUID id = page.getId();
    index(session, "PAGE", id, "title", List.of(page.getDisplayName(), apiName));
    index(session, "PAGE", id, "synonyms", synonyms);
    if (page.getDescription() != null) {
      index(session, "PAGE", id, "description", List.of(page.getDescription()));
    }
    List<String> names =
        new ArrayList<>(
            links.stream()
                .filter(link -> "POSTGRES_TABLE".equals(link.getAssetType()))
                .map(PageAssetLinkDAO::getAssetUuid)
                .filter(Objects::nonNull)
                .distinct()
                .map(assetNames::get)
                .filter(Objects::nonNull)
                .toList());
    if ("POSTGRES_TABLE".equals(page.getMappingType()) && page.getMappingUuid() != null) {
      String mappingName = assetNames.get(page.getMappingUuid());
      if (mappingName != null) names.add(mappingName);
      if (page.getPageColumn() != null) names.add(page.getPageColumn());
    }
    index(session, "PAGE", id, "asset", names);
    if (page.getBody() != null) index(session, "PAGE", id, "body", List.of(page.getBody()));
  }

  void indexSnippet(Session session, UUID id, Connectors.Item item) {
    index(session, "SNIPPET", id, "title", List.of(item.title()));
    index(session, "SNIPPET", id, "synonyms", item.synonyms());
    var assets = new ArrayList<>(item.tables());
    if (item.column() != null) assets.add(item.column());
    index(session, "SNIPPET", id, "asset", assets);
    index(session, "SNIPPET", id, "body", List.of(item.body()));
  }

  private static void index(
      Session session, String recordType, UUID recordId, String field, List<String> texts) {
    List<String> terms = new ArrayList<>();
    texts.forEach(text -> terms.addAll(KnowledgeTokenizer.tokens(text)));
    Map<String, Integer> frequencies = new LinkedHashMap<>();
    terms.forEach(term -> frequencies.merge(term, 1, Integer::sum));
    frequencies.forEach(
        (term, frequency) ->
            session.persist(
                KnowledgeTermDAO.builder()
                    .id(UUID.randomUUID())
                    .recordType(recordType)
                    .recordId(recordId)
                    .field(field)
                    .term(term)
                    .tf(frequency)
                    .fieldLength(terms.size())
                    .build()));
  }
}
