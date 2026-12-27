package life.awordlater.shared.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import life.awordlater.shared.configuration.properties.SecurityProperties;
import org.springframework.stereotype.Component;

@Component
public class TokenService {

  private final SecureRandom random = new SecureRandom();
  private final SecurityProperties securityProperties;

  public TokenService(SecurityProperties securityProperties) {
    this.securityProperties = securityProperties;
  }

  public String issue() {
    byte[] bytes = new byte[securityProperties.tokenBytes()];
    random.nextBytes(bytes);
    return HexFormat.of().formatHex(bytes);
  }

  public String digest(String token) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  public boolean isWellFormed(String token) {
    return token != null && token.matches("[a-f0-9]{64}");
  }
}
