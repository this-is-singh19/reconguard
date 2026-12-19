package io.reconguard.reconciliation.notification;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * G5.7: real SMTP transport. Only created when {@code spring.mail.host} is set; otherwise {@link LoggingEmailTransport}
 * (the @Fallback) stays in charge. Plain-text mail. Failures propagate so the dispatcher's retry policy applies.
 */
@Component
@ConditionalOnProperty("spring.mail.host")
public class SmtpEmailTransport implements EmailTransport {

    private final JavaMailSender sender;
    private final String from;

    public SmtpEmailTransport(JavaMailSender sender,
                              @Value("${reconguard.notifications.email.from:reconguard@localhost}") String from) {
        this.sender = sender;
        this.from = from;
    }

    @Override
    public void send(List<String> to, String subject, String body) {
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setFrom(from);
        msg.setTo(to.toArray(String[]::new));
        msg.setSubject(subject);
        msg.setText(body);
        sender.send(msg);
    }
}
