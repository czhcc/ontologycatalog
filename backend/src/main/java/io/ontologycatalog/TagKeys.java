// Adapted from Unity Catalog TagKeys (Apache-2.0); use Java validation errors.
package io.ontologycatalog;

import static io.ontologycatalog.Model.invalid;

/**
 * Validates tag keys. A key is 1-256 characters, case-sensitive, with no control characters and no
 * leading or trailing whitespace. Keys under {@code system.} and {@code uc.} are reserved: there
 * are no system tags, and this server never accepts one, on assignment or on a policy.
 */
public final class TagKeys {
  public static final int MAX_KEY_LENGTH = 256;

  private TagKeys() {}

  public static void validate(String key) {
    if (key == null || key.isEmpty()) {
      throw invalid("Tag key must not be empty.");
    }
    if (key.length() > MAX_KEY_LENGTH) {
      throw invalid("Tag key is too long: it must have at most " + MAX_KEY_LENGTH + " characters.");
    }
    if (isWhitespace(key.charAt(0)) || isWhitespace(key.charAt(key.length() - 1))) {
      throw invalid("Tag key must not start or end with whitespace: " + key);
    }
    for (int i = 0; i < key.length(); i++) {
      char c = key.charAt(i);
      if (Character.isISOControl(c)) {
        throw invalid("Tag key must not contain control characters: " + key);
      }
    }
    if (key.startsWith("system.") || key.startsWith("uc.")) {
      throw invalid("Tag key is reserved: " + key);
    }
  }

  private static boolean isWhitespace(char c) {
    return Character.isWhitespace(c) || Character.isSpaceChar(c);
  }
}
