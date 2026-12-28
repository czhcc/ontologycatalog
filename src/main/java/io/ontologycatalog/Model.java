package io.ontologycatalog;

import java.util.List;

public record Model(String domain, String description, List<ObjectType> objects, List<Link> links) {
  public record ObjectType(
      String name,
      String label,
      String key,
      String title,
      List<Source> sources,
      List<Property> properties) {
    Property property(String field) {
      return properties.stream()
          .filter(p -> p.name.equals(field))
          .findFirst()
          .orElseThrow(() -> invalid(name + " 缺少属性 " + field));
    }
  }

  public record Source(String table, String column) {}

  public record Property(String name, String label, String type, String table, String column) {}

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
      String targetLink) {}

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
