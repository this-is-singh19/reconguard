package io.reconguard.reconciliation.notification;

import org.springframework.stereotype.Component;

@Component
public class EmailChannel implements NotificationChannel {

    private final EmailTransport transport;

    public EmailChannel(EmailTransport transport) {
        this.transport = transport;
    }

    @Override public String name() { return "email"; }

    @Override public boolean enabledFor(NotificationConfig c) { return !c.emailTo().isEmpty(); }

    @Override
    public void send(NotificationEvent e, NotificationConfig c) throws Exception {
        transport.send(c.emailTo(), "[ReconGuard][" + e.kind() + "][" + e.severity() + "] " + e.title(), e.message());
    }
}
