package br.com.michael.amigosecreto.email;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "app.email")
public record EmailProperties(
        boolean enabled,
        String fromEmail,
        String fromName,
        String replyTo,
        Brevo brevo,
        int dailyLimit,
        int eventDailyLimit,
        int authDailyLimit) {

    public static final int DEFAULT_DAILY_LIMIT = 250;
    public static final int DEFAULT_EVENT_DAILY_LIMIT = 100;
    public static final int DEFAULT_AUTH_DAILY_LIMIT = 50;

    @ConstructorBinding
    public EmailProperties {
        dailyLimit = dailyLimit > 0 ? dailyLimit : DEFAULT_DAILY_LIMIT;
        eventDailyLimit = eventDailyLimit > 0 ? eventDailyLimit : DEFAULT_EVENT_DAILY_LIMIT;
        authDailyLimit = authDailyLimit > 0 ? authDailyLimit : DEFAULT_AUTH_DAILY_LIMIT;
    }

    public EmailProperties(
            boolean enabled,
            String fromEmail,
            String fromName,
            String replyTo,
            Brevo brevo) {
        this(
                enabled,
                fromEmail,
                fromName,
                replyTo,
                brevo,
                DEFAULT_DAILY_LIMIT,
                DEFAULT_EVENT_DAILY_LIMIT,
                DEFAULT_AUTH_DAILY_LIMIT);
    }

    public EmailProperties(
            boolean enabled,
            String fromEmail,
            String fromName,
            String replyTo,
            Brevo brevo,
            int dailyLimit,
            int eventDailyLimit) {
        this(
                enabled,
                fromEmail,
                fromName,
                replyTo,
                brevo,
                dailyLimit,
                eventDailyLimit,
                DEFAULT_AUTH_DAILY_LIMIT);
    }

    public record Brevo(String apiKey, boolean sandbox) {
    }
}
