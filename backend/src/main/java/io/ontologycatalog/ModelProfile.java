// Adapted from czhcc/agent-graph (f5472de), model management.
package io.ontologycatalog;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "oc_model_profile")
class ModelProfile {
  @Id UUID id = UUID.randomUUID();

  @Column(length = 80)
  String name;

  @Column(length = 512)
  String baseUrl;

  @Column(length = 200)
  String modelName;

  @Column(columnDefinition = "text")
  String encryptedKey;

  enum Type {
    CHAT,
    EMBEDDING
  }

  @Enumerated(EnumType.STRING)
  @org.hibernate.annotations.JdbcTypeCode(java.sql.Types.VARCHAR)
  @Column(length = 16, nullable = false)
  Type modelType = Type.CHAT;

  Integer dimensions;
  boolean enabled;
  boolean preferred;
  @Version long version;
}
