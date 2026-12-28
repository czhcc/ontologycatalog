package io.ontologycatalog;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BusinessSourceTest {
  @Test
  void encryptsWithFreshNonceAndBindsToCode(@TempDir Path tmp) throws Exception {
    Path path = tmp.resolve("key");
    SourceSecrets vault = new SourceSecrets("", path.toString());
    String first = vault.seal("a", "sensitive");
    assertNotEquals(first, vault.seal("a", "sensitive"));
    assertFalse(first.contains("sensitive"));
    assertEquals("sensitive", new SourceSecrets("", path.toString()).open("a", first));
    assertEquals("sensitive", new SourceSecrets(Files.readString(path), "unused").open("a", first));
    assertThrows(IllegalArgumentException.class, () -> vault.open("b", first));
    Files.delete(path);
    assertThrows(IllegalArgumentException.class, () -> vault.open("a", first));
    assertFalse(Files.exists(path));
    assertThrows(
        IllegalArgumentException.class,
        () -> new SourceSecrets("wrong", "unused").seal("a", "sensitive"));
  }

  @Test
  void grantsNeverCrossNamespaces() {
    var assets = new HashSet<String>();
    var access = new Access("u", "VIEWER", 1, Map.of(), assets, Set.of());
    assets.add("hr");
    assertTrue(access.table("hr.people"));
    assertFalse(access.table("p:hr.people"));
    assets.add("p:hr.people");
    assertFalse(access.table("p:hr.pay"));
    assets.add("p:hr");
    assertTrue(access.table("p:hr.pay"));
    assertFalse(access.table("p:finance.pay"));
    assets.add("p:*");
    assertTrue(access.table("p:finance.pay"));
    assertFalse(access.table("pp:finance.pay"));
    assertFalse(access.table("finance.pay"));
    assets.add("default:*");
    assertTrue(access.table("finance.pay"));
  }

  @Test
  void legacyPathsRemainStable() {
    assertEquals("hr.people", Postgres.path("default", "hr.people"));
    assertEquals("pay:hr.people", Postgres.path("pay", "hr.people"));
    assertEquals("default", Postgres.code("hr.people"));
    assertEquals("pay", Postgres.code("pay:hr.people"));
  }
}
