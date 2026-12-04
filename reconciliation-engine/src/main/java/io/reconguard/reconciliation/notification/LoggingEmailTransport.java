package io.reconguard.reconciliation.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/** Placeholder transport (no SMTP dependency in this module): logs the mail. Marked as fallback so a real one wins. */
@Component
@org.springframework.context.annotation.Fallback
public class LoggingEmailTransport implements EmailTransport {

    private static final Logger log = LoggerFactory.getLogger(LoggingEmailTransport.class);

    @Override
    public void send(List<String> to, String subject, String body) {
        log.info("EMAIL (no SMTP transport configured) to={} subject={} body={}", to, subject, body);
    }
}
