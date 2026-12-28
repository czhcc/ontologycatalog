package io.ontologycatalog;

import java.util.*;

public record Model(
    String domain,
    String description,
    List<ObjectType> objects,
    List<Link> links,
    String subtitle,
    String tagKey,
    String iconName,
    String iconColor) {
  public Model(String domain, String description, List<ObjectType> objects, List<Link> links) {
    this(domain, description, objects, links, null, null, null, null);
  }

  public record Ref(String category, UUID target, String url, String table) {}

  public record Notes(
      String description,
      String body,
      String owner,
      List<String> synonyms,
      List<Ref> refs,
      String axioms) {
    public Notes {
      synonyms = KnowledgeRules.normalizeSynonyms(synonyms);
      refs = refs == null ? List.of() : refs;
    }
  }

  public static Notes notes(Notes value) {
    return value == null ? new Notes(null, null, null, null, null, null) : value;
  }

  public record ObjectType(
      String name,
      String label,
      String key,
      String title,
      List<Source> sources,
      List<Property> properties,
      UUID id,
      Notes notes) {
    public ObjectType(
        String name,
        String label,
        String key,
        String title,
        List<Source> sources,
        List<Property> properties) {
      this(name, label, key, title, sources, properties, null, null);
    }

    public ObjectType {
      if (sources == null) sources = List.of();
      if (properties == null) properties = List.of();
      if (key == null) key = "id";
      if (title == null) title = key;
    }

    Property property(String field) {
      return properties.stream()
          .filter(p -> p.name.equals(field))
          .findFirst()
          .orElseThrow(() -> invalid(name + " 缺少属性 " + field));
    }
  }

  public record Source(String table, String column) {}

  public record Property(
      String name, String label, String type, String table, String column, UUID id, Notes notes) {
    public Property(String name, String label, String type, String table, String column) {
      this(name, label, type, table, column, null, null);
    }
  }

  public record Link(
      String name,
      String inverse,
      String label,
      String from,
      String to,
      String method,
      String cardinality,
      String foreignProperty,
      String table,
      String sourceColumn,
      String targetColumn,
      String backing,
      String sourceLink,
      String targetLink,
      UUID id,
      Notes notes) {
    public Link {
      if (method == null) method = "LOGICAL";
    }
  }

  // A logical relationship may point to a published CLASS in another domain.
  static boolean external(String name) {
    return name != null && name.startsWith("@");
  }

  UUID endpoint(String name) {
    require(name != null, "关系缺少端点");
    if (!external(name)) return object(name).id();
    try {
      return UUID.fromString(name.substring(1));
    } catch (IllegalArgumentException e) {
      throw invalid("跨域端点应为 @UUID");
    }
  }

  ObjectType object(String name) {
    return objects.stream()
        .filter(o -> o.name.equals(name))
        .findFirst()
        .orElseThrow(() -> invalid("未知对象类型 " + name));
  }

  Link link(String name) {
    return links.stream()
        .filter(l -> l.name.equals(name))
        .findFirst()
        .orElseThrow(() -> invalid("未知关系 " + name));
  }

  static IllegalArgumentException invalid(String message) {
    return new IllegalArgumentException(message);
  }

  static void require(boolean valid, String message) {
    if (!valid) throw invalid(message);
  }
}
