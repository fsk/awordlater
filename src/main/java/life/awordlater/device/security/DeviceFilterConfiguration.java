package life.awordlater.device.security;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class DeviceFilterConfiguration {

  @Bean
  FilterRegistrationBean<DeviceAccessFilter> deviceAccessFilterRegistration(
      DeviceAccessFilter filter) {
    FilterRegistrationBean<DeviceAccessFilter> registration = new FilterRegistrationBean<>(filter);
    registration.setEnabled(false);
    return registration;
  }
}
