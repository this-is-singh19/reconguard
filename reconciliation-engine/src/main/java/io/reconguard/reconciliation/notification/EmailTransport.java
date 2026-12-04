package io.reconguard.reconciliation.notification;

import java.util.List;

/** G5.7: SMTP seam. Default is {@link LoggingEmailTransport}; supply your own bean to deliver real mail. */
public interface EmailTransport {
    void send(List<String> to, String subject, String body) throws Exception;
}
