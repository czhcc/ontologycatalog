package io.ontologycatalog;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class SourceSecrets {
  private final String configured;
  private final Path file;
  private final SecureRandom rng = new SecureRandom();

  SourceSecrets(
      @Value("${OC_SOURCE_KEY:}") String configured,
      @Value("${OC_SOURCE_KEY_FILE:./data/source.key}") String file) {
    this.configured = configured;
    this.file = Path.of(file).toAbsolutePath();
  }

  private synchronized SecretKey key(boolean create) throws Exception {
    String encoded = configured;
    if (encoded.isBlank()) {
      if (create && !Files.exists(file)) {
        Files.createDirectories(file.getParent());
        byte[] bytes = new byte[32];
        rng.nextBytes(bytes);
        if (file.getFileSystem().supportedFileAttributeViews().contains("posix"))
          Files.createFile(
              file,
              PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        else Files.createFile(file);
        Files.writeString(
            file, Base64.getEncoder().encodeToString(bytes), StandardOpenOption.WRITE);
      }
      encoded = Files.readString(file).strip();
    }
    byte[] raw = Base64.getDecoder().decode(encoded);
    if (raw.length != 32) throw new InvalidKeyException();
    return new SecretKeySpec(raw, "AES");
  }

  private Cipher cipher(int mode, String code, byte[] nonce) throws Exception {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(mode, key(mode == Cipher.ENCRYPT_MODE), new GCMParameterSpec(128, nonce));
    cipher.updateAAD(code.getBytes(UTF_8));
    return cipher;
  }

  String seal(String code, String password) {
    try {
      byte[] nonce = new byte[12];
      rng.nextBytes(nonce);
      var enc = Base64.getEncoder();
      return enc.encodeToString(nonce)
          + "."
          + enc.encodeToString(
              cipher(Cipher.ENCRYPT_MODE, code, nonce).doFinal(password.getBytes(UTF_8)));
    } catch (Exception e) {
      throw Model.invalid("无法使用业务数据源密钥，请检查 OC_SOURCE_KEY 或密钥文件");
    }
  }

  String open(String code, String value) {
    try {
      var parts = value.split("[.]");
      var dec = Base64.getDecoder();
      return new String(
          cipher(Cipher.DECRYPT_MODE, code, dec.decode(parts[0])).doFinal(dec.decode(parts[1])),
          UTF_8);
    } catch (Exception e) {
      throw Model.invalid("业务源密码解密失败，请检查原始密钥");
    }
  }
}
