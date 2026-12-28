// From Unity Catalog ontology (Apache-2.0). Java package changed.
package io.ontologycatalog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(
    name = "uc_knowledge_terms",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uq_knowledge_terms_typed",
            columnNames = {"record_type", "record_id", "field", "term"}),
    indexes = {@Index(name = "idx_knowledge_terms_term", columnList = "term")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
@Builder
public class KnowledgeTermDAO {
  @Column(name = "page_ref")
  private UUID pageRef;

  @Column(name = "snippet_ref")
  private UUID snippetRef;

  @jakarta.persistence.PrePersist
  void reference() {
    if ("PAGE".equals(recordType)) pageRef = recordId;
    else snippetRef = recordId;
  }

  @Id
  @Column(name = "id", nullable = false)
  private UUID id;

  @Column(name = "record_type", nullable = false, length = 8)
  private String recordType;

  @Column(name = "record_id", nullable = false)
  private UUID recordId;

  @Column(name = "field", nullable = false, length = 16)
  private String field;

  @Column(name = "term", nullable = false, length = 128)
  private String term;

  @Column(name = "tf", nullable = false)
  private Integer tf;

  @Column(name = "field_length", nullable = false)
  private Integer fieldLength;
}
