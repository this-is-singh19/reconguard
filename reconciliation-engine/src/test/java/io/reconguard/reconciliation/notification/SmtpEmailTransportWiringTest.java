package io.reconguard.reconciliation.notification;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** G5.7: SMTP transport wins over the @Fallback logger only when spring.mail.host is set. */
class SmtpEmailTransportWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(LoggingEmailTransport.class, SmtpEmailTransport.class)
            .withBean(JavaMailSender.class, () -> mock(JavaMailSender.class));

    @Test
    void smtpTransportWinsWhenHostConfigured() {
        runner.withPropertyValues("spring.mail.host=smtp.test")
                .run(ctx -> assertThat(ctx.getBean(EmailTransport.class)).isInstanceOf(SmtpEmailTransport.class));
    }

    @Test
    void loggingFallbackUsedWhenHostUnset() {
        new ApplicationContextRunner()
                .withUserConfiguration(LoggingEmailTransport.class)
                .run(ctx -> assertThat(ctx.getBean(EmailTransport.class)).isInstanceOf(LoggingEmailTransport.class));
        runner.run(ctx -> assertThat(ctx).doesNotHaveBean(SmtpEmailTransport.class));
    }
}
