package br.com.michael.amigosecreto.account;

import br.com.michael.amigosecreto.email.EmailContent;
import br.com.michael.amigosecreto.email.EmailContentBuilder;
import br.com.michael.amigosecreto.email.EmailMessage;
import br.com.michael.amigosecreto.email.EmailProperties;
import br.com.michael.amigosecreto.email.EmailSendResult;
import br.com.michael.amigosecreto.email.EmailSender;
import br.com.michael.amigosecreto.notification.EmailQuotaGuard;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Envia e-mails transacionais de autenticação (confirmação de e-mail e
 * redefinição de senha), respeitando o sub-teto diário em {@link EmailQuotaGuard}
 * e sem registrar endereço de e-mail ou token em logs.
 */
@Component
public class AuthEmailMailer {

    private static final Logger log = LoggerFactory.getLogger(AuthEmailMailer.class);

    private final EmailProperties properties;
    private final EmailSender emailSender;
    private final EmailContentBuilder contentBuilder;
    private final EmailQuotaGuard emailQuotaGuard;

    public AuthEmailMailer(
            EmailProperties properties,
            EmailSender emailSender,
            EmailContentBuilder contentBuilder,
            EmailQuotaGuard emailQuotaGuard) {
        this.properties = properties;
        this.emailSender = emailSender;
        this.contentBuilder = contentBuilder;
        this.emailQuotaGuard = emailQuotaGuard;
    }

    public boolean sendEmailVerification(String accountName, String toEmail, String rawToken) {
        EmailContent content = contentBuilder.buildEmailVerification(accountName, rawToken);
        return send(accountName, toEmail, content);
    }

    public boolean sendPasswordReset(String accountName, String toEmail, String rawToken) {
        EmailContent content = contentBuilder.buildPasswordReset(accountName, rawToken);
        return send(accountName, toEmail, content);
    }

    private boolean send(String accountName, String toEmail, EmailContent content) {
        if (!properties.enabled()) {
            return false;
        }
        if (!emailQuotaGuard.allowAuthSend()) {
            log.warn("Envio de e-mail de autenticação suprimido: sub-teto diário atingido.");
            return false;
        }

        EmailMessage message = new EmailMessage(
                toEmail,
                accountName,
                content.subject(),
                content.html(),
                content.text(),
                UUID.randomUUID(),
                content.tags());

        try {
            EmailSendResult result = emailSender.send(message);
            if (result.accepted()) {
                emailQuotaGuard.recordAuthSend();
                return true;
            }
            log.warn("Provedor recusou e-mail de autenticação: {}", result.errorCode());
            return false;
        } catch (RuntimeException exception) {
            log.warn(
                    "Falha ao enviar e-mail de autenticação: {}",
                    exception.getClass().getSimpleName());
            return false;
        }
    }
}
