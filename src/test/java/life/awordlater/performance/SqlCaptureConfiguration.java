package life.awordlater.performance;

import javax.sql.DataSource;
import life.awordlater.usage.SqlStatementCapture;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration
class SqlCaptureConfiguration {

  @Bean
  static BeanPostProcessor sqlCaptureProcessor() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource dataSource && !(bean instanceof SqlStatementCapture)) {
          return new SqlStatementCapture(dataSource);
        }
        return bean;
      }
    };
  }
}
