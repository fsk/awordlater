package life.awordlater.shared.configuration.properties;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "awordlater.security")
public record SecurityProperties(
    @Min(4) @Max(31) int bcryptStrength,
    @Min(16) int tokenBytes,
    @Min(1) int bcryptMaxPasswordBytes) {}
