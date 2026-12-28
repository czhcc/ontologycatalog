package io.ontologycatalog;

import java.util.*;

/** One adapter per driver. Paths inside a session are local schema.table names. */
interface BusinessAdapter {
  String driver();

  Session open(
      String code, String url, String user, String password, List<String> schemas, int size);

  interface Session extends AutoCloseable, FieldCatalog {
    List<String> available();

    List<GenerationMetadata.Table> metadata();

    List<Map<String, Object>> query(String sql, Object... params);

    String table(String path);

    default boolean nativeJoins() {
      return false;
    }

    default String identifier(String name) {
      return Postgres.quote(name);
    }

    default String text(String name) {
      return "cast(" + identifier(name) + " as varchar)";
    }

    void close();
  }
}
