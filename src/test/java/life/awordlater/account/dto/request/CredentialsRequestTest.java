package life.awordlater.account.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CredentialsRequestTest {

  @Test
  void normalizedEmailUsesRootLocale() {
    CredentialsRequest request = new CredentialsRequest("User@Example.ORG", "password1", "UTC");

    assertThat(request.normalizedEmail()).isEqualTo("user@example.org");
  }
}
