// Adapted from Unity Catalog ontology KnowledgeTurtle (Apache-2.0).
// Use a single published model and resolve PostgreSQL assets directly.
package io.ontologycatalog;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

final class KnowledgeTurtle {
  private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeTurtle.class);
  private static final ObjectMapper JSON = new ObjectMapper();
  private final String base;
  private final StringBuilder declarations = new StringBuilder();
  private final Set<String> declared = new HashSet<>();

  private KnowledgeTurtle(String domain) {
    base = "urn:ontologycatalog:" + segment(domain) + ":";
  }

  static String export(Catalog.Snapshot snapshot) {
    return export(snapshot, List.of());
  }

  static String export(Catalog.Snapshot snapshot, List<Workspace.Edition> pages) {
    Model model = snapshot.model();
    return new KnowledgeTurtle(model.domain()).render(model, snapshot.revision(), pages);
  }

  private String render(Model model, long revision, List<Workspace.Edition> pages) {
    StringBuilder out = new StringBuilder();
    out.append("@prefix skos: <http://www.w3.org/2004/02/skos/core#> .\n")
        .append("@prefix dcterms: <http://purl.org/dc/terms/> .\n")
        .append("@prefix dcat: <http://www.w3.org/ns/dcat#> .\n")
        .append("@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .\n")
        .append("@prefix owl: <http://www.w3.org/2002/07/owl#> .\n")
        .append("@prefix xsd: <http://www.w3.org/2001/XMLSchema#> .\n")
        .append("@prefix uc: <https://unitycatalog.io/ns/knowledge#> .\n\n");

    out.append("@prefix oc: <urn:ontologycatalog:ns:> .\n\n");
    String domain = resource("domains/" + model.domain());
    Node scheme = new Node(domain, "skos:ConceptScheme, uc:Domain");
    scheme.prop("skos:prefLabel", literal(model.domain()));
    scheme.prop("oc:revision", Long.toString(revision));
    if (model.description() != null)
      scheme.prop("dcterms:description", literal(model.description()));
    out.append(scheme.finish());
    for (var object : model.objects()) {
      String cls = resource("classes/" + object.name());
      Node node = page(cls, domain, object.label(), "ClassPage", "owl:Class");
      details(node, object.id(), object.notes());
      node.prop("oc:key", literal(object.key()));
      node.prop("oc:title", literal(object.title()));
      for (var source : object.sources()) {
        node.prop("uc:mapsTo", asset(source.table()));
        node.prop("oc:keyColumn", column(source.table(), source.column()));
      }
      out.append(node.finish());
      for (var property : object.properties()) {
        Node p =
            page(
                propertyId(object.name(), property.name()),
                domain,
                property.label(),
                "PropertyPage",
                "owl:DatatypeProperty");
        p.prop("rdfs:domain", cls);
        String range = datatype(property.type());
        if (range != null) p.prop("rdfs:range", range);
        details(p, property.id(), property.notes());
        if (!MappingValidator.blank(property.table())) {
          p.prop("uc:mapsTo", asset(property.table()));
          p.prop("uc:mapsToColumn", column(property.table(), property.column()));
        }
        out.append(p.finish());
      }
    }
    for (var link : model.links()) {
      Node rel =
          page(
              resource("relationships/" + link.name()),
              domain,
              link.label(),
              "RelationshipPage",
              "owl:ObjectProperty");
      rel.prop(
          "rdfs:domain",
          Model.external(link.from())
              ? stable(model.endpoint(link.from()))
              : resource("classes/" + link.from()));
      rel.prop(
          "rdfs:range",
          Model.external(link.to())
              ? stable(model.endpoint(link.to()))
              : resource("classes/" + link.to()));
      details(rel, link.id(), link.notes());
      if (link.cardinality() != null) cardinality(rel, link.cardinality());
      rel.prop("oc:inverseName", literal(link.inverse()));
      rel.prop("oc:method", literal(link.method()));
      switch (link.method()) {
        case "LOGICAL" -> {}
        case "FOREIGN_KEY" ->
            rel.prop("oc:foreignProperty", propertyId(link.from(), link.foreignProperty()));
        case "JOIN_TABLE" -> {
          rel.prop("uc:mapsTo", asset(link.table()));
          rel.prop("oc:sourceColumn", column(link.table(), link.sourceColumn()));
          rel.prop("oc:targetColumn", column(link.table(), link.targetColumn()));
        }
        case "OBJECT_BACKED" -> {
          rel.prop("oc:backingClass", resource("classes/" + link.backing()));
          rel.prop("oc:sourceLink", resource("relationships/" + link.sourceLink()));
          rel.prop("oc:targetLink", resource("relationships/" + link.targetLink()));
        }
        default -> throw new IllegalStateException("Unknown link method");
      }
      out.append(rel.finish());
    }
    for (var edition : pages) {
      var page = edition.page();
      var n = new Node(stable(page.id()), "skos:Concept, uc:Page");
      n.prop("skos:inScheme", domain);
      n.prop("skos:prefLabel", literal(page.title()));
      n.prop("uc:pageType", "uc:DefaultPage");
      details(n, null, page.notes());
      out.append(n.finish());
    }
    return out.append(declarations).toString();
  }

  private static String stable(UUID id) {
    return "<urn:ontologycatalog:pages:" + id + ">";
  }

  // UC KnowledgeTurtle.pageLink predicates, with UUID anchors across domains.
  private void details(Node node, UUID id, Model.Notes n) {
    if (id != null) node.prop("owl:sameAs", stable(id));
    if (n == null) return;
    if (n.body() != null) node.prop("skos:scopeNote", literal(n.body()));
    if (n.description() != null) node.prop("skos:definition", literal(n.description()));
    if (n.owner() != null) node.prop("uc:ownerId", literal(n.owner()));
    if (n.axioms() != null) node.prop("uc:axioms", literal(n.axioms()));
    for (var alias : n.synonyms()) node.prop("skos:altLabel", literal(alias));
    for (var ref : n.refs()) {
      String predicate =
          switch (ref.category()) {
            case "SOURCE" -> "dcterms:source";
            case "CHILD_OF" -> "rdfs:subClassOf";
            case "EQUIVALENT_TO" -> "owl:equivalentClass";
            case "REPLACES" -> "dcterms:replaces";
            case "CHILD_RELATIONSHIP_OF" -> "rdfs:subPropertyOf";
            case "EQUIVALENT_RELATIONSHIP" -> "owl:equivalentProperty";
            default -> "rdfs:seeAlso";
          };
      node.prop(
          predicate,
          ref.target() != null
              ? stable(ref.target())
              : ref.url() != null
                  ? "<" + java.net.URI.create(ref.url()).toASCIIString() + ">"
                  : asset(ref.table()));
    }
  }

  private String propertyId(String owner, String property) {
    return resource("properties/" + owner + "." + property);
  }

  private Node page(String id, String domain, String label, String type, String owlType) {
    Node node = new Node(id, "skos:Concept, uc:Page");
    node.prop("skos:inScheme", domain);
    node.prop("skos:prefLabel", literal(label));
    node.prop("uc:pageType", "uc:" + type);
    node.prop("a", owlType);
    node.prop("rdfs:label", literal(label));
    return node;
  }

  private String column(String table, String name) {
    String mapped = asset(table);
    return mapped.substring(0, mapped.length() - 1) + "/columns/" + segment(name) + ">";
  }

  private String asset(String table) {
    String iri = resource("tables/" + table);
    if (declared.add(iri)) {
      Node node = new Node(iri, "uc:Table, dcat:Dataset");
      node.prop("rdfs:label", literal(table));
      node.prop("uc:fullName", literal(table));
      declarations.append(node.finish());
    }
    return iri;
  }

  private static String datatype(String value) {
    return switch (value) {
      case "STRING" -> "xsd:string";
      case "INT" -> "xsd:integer";
      case "DECIMAL" -> "xsd:decimal";
      case "FLOAT" -> "xsd:float";
      case "BOOLEAN" -> "xsd:boolean";
      case "DATE" -> "xsd:date";
      case "DATETIME" -> "xsd:dateTime";
      case "URI" -> "xsd:anyURI";
      default -> {
        LOGGER.warn("Unknown datatype in Turtle export; omitting range");
        yield null;
      }
    };
  }

  private static void cardinality(Node node, String value) {
    switch (value) {
      case "MANY_TO_ONE" -> node.prop("a", "owl:FunctionalProperty");
      case "ONE_TO_MANY" -> node.prop("a", "owl:InverseFunctionalProperty");
      case "ONE_TO_ONE" -> {
        node.prop("a", "owl:FunctionalProperty");
        node.prop("a", "owl:InverseFunctionalProperty");
      }
      case "MANY_TO_MANY" -> {}
      default -> {
        LOGGER.warn("Unknown cardinality in Turtle export; omitting cardinality");
        return;
      }
    }
    node.prop("uc:cardinality", individual(value));
  }

  private String resource(String name) {
    int slash = name.indexOf('/');
    if (slash < 0) throw new IllegalStateException("Invalid export resource name");
    return "<" + base + name.substring(0, slash + 1) + segment(name.substring(slash + 1)) + ">";
  }

  private static String segment(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A");
  }

  private static String literal(String text) {
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (Character.isHighSurrogate(c)) {
        if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
          throw new IllegalStateException("Invalid Unicode in exported content");
        }
        i++;
      } else if (Character.isLowSurrogate(c)) {
        throw new IllegalStateException("Invalid Unicode in exported content");
      }
    }
    return JSON.writeValueAsString(text);
  }

  private static String individual(String value) {
    StringBuilder name = new StringBuilder("uc:");
    for (String part : value.split("_")) {
      String lower = part.toLowerCase(Locale.ROOT);
      if (!lower.isEmpty()) {
        name.append(Character.toUpperCase(lower.charAt(0))).append(lower.substring(1));
      }
    }
    return name.toString();
  }

  private static final class Node {
    private final StringBuilder value;

    Node(String subject, String type) {
      value = new StringBuilder(subject).append(" a ").append(type);
    }

    void prop(String predicate, String object) {
      value.append(" ;\n  ").append(predicate).append(' ').append(object);
    }

    String finish() {
      return value.append(" .\n").toString();
    }
  }
}
