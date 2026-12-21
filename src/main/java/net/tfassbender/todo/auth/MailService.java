package net.tfassbender.todo.auth;

import io.quarkus.mailer.Mail;
import io.quarkus.mailer.Mailer;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the account mails. SMTP settings are the quarkus.mailer.* properties.
 */
@ApplicationScoped
public class MailService {

  private static final Logger log = LoggerFactory.getLogger(MailService.class);

  @Inject
  Mailer mailer;

  /**
   * Base URL of the web app as users reach it (behind the reverse proxy), used for the links in mails.
   */
  @ConfigProperty(name = "todo.public-url")
  String publicUrl;

  public void sendVerificationMail(String to, String displayName, String token) {
    String link = baseUrl() + "/verify.html?token=" + token;
    send(to, "Confirm your email address", //
            "Hello " + displayName + ",\n\n" //
                    + "please confirm your email address to activate your TODO account:\n\n" //
                    + link + "\n\n" //
                    + "If you didn't register, you can ignore this mail.\n");
  }

  public void sendAccountExistsMail(String to, String displayName) {
    send(to, "You already have an account", //
            "Hello " + displayName + ",\n\n" //
                    + "someone tried to register a TODO account with this email address, but you already have one.\n" //
                    + "If you forgot your password, you can reset it here:\n\n" //
                    + baseUrl() + "/reset-password.html\n\n" //
                    + "If this wasn't you, you can ignore this mail.\n");
  }

  public void sendPasswordResetMail(String to, String displayName, String token) {
    String link = baseUrl() + "/reset-password.html?token=" + token;
    send(to, "Reset your password", //
            "Hello " + displayName + ",\n\n" //
                    + "use this link within one hour to choose a new password for your TODO account:\n\n" //
                    + link + "\n\n" //
                    + "If you didn't ask for this, you can ignore this mail. Your password stays unchanged.\n");
  }

  private void send(String to, String subject, String text) {
    try {
      mailer.send(Mail.withText(to, subject, text));
    }
    catch (RuntimeException e) {
      // don't tell the client - the response must not depend on whether a mail was sent
      log.error("Failed to send mail '{}'", subject, e);
    }
  }

  private String baseUrl() {
    return publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
  }
}
