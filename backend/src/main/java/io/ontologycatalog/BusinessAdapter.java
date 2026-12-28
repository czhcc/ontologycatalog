package io.ontologycatalog;

import java.util.*;

/** One adapter per driver. Paths inside a session are local schema.table names. */
interface BusinessAdapter {
  String driver();

  Session open(
      String code, String url, String user, String password, List<String> schemas, int size);

  String url(String host, int port, String database);

  interface Session extends AutoCloseable, FieldCatalog {
    List<String> available();

    List<GenerationMetadata.Table> metadata();

    List<Map<String, Object>> query(String sql, Object... params);

    String table(String path);

    void close();
  }
}
