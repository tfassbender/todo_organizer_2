package net.tfassbender.todo.auth;

import io.quarkus.elytron.security.common.BcryptUtil;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import net.tfassbender.todo.dto.OneTimeTokenDto;
import net.tfassbender.todo.dto.UserAccountDto;
import net.tfassbender.todo.dto.UserDto;
import net.tfassbender.todo.dto.WorkspaceDto;
import net.tfassbender.todo.exception.ApiException;
import net.tfassbender.todo.service.SettingsService;
import net.tfassbender.todo.workspace.WorkspaceService;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Registration, email verification, login, password reset and account deletion (auth mode "users").
 * <p>
 * Register, resend-verification and forgot-password behave the same whether or not the email exists, so nobody can
 * find out which addresses have an account. Login always checks a bcrypt hash, also for unknown emails, so the
 * response time doesn't tell either.
 */
@ApplicationScoped
public class AccountService {

  private static final Logger log = LoggerFactory.getLogger(AccountService.class);

  public static final int MIN_PASSWORD_LENGTH = 8;
  private static final int MAX_PASSWORD_LENGTH = 72; // bcrypt ignores everything after 72 bytes
  private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
  private static final Duration VERIFICATION_VALIDITY = Duration.ofDays(7);
  private static final Duration RESET_VALIDITY = Duration.ofHours(1);
  // compared against for unknown emails, so a login takes as long as for an existing account
  private static final String DUMMY_HASH = BcryptUtil.bcryptHash("dummy password for timing");

  @ConfigProperty(name = "todo.registration.enabled", defaultValue = "false")
  boolean registrationEnabled;

  /**
   * The account registered with this email is the admin. It also owns the files that were in todos.path before
   * mode "users" was switched on.
   */
  @ConfigProperty(name = "todo.admin.email")
  Optional<String> adminEmail;

  @Inject
  UserStore userStore;

  @Inject
  SessionService sessionService;

  @Inject
  OneTimeTokenService oneTimeTokenService;

  @Inject
  WorkspaceService workspaceService;

  @Inject
  SettingsService settingsService;

  @Inject
  MailService mailService;

  public boolean isAdmin(UserAccountDto account) {
    return isAdminEmail(account.email);
  }

  public UserDto toDto(UserAccountDto account) {
    return UserDto.of(account, isAdmin(account));
  }

  /**
   * Registration is open while it is enabled, and for the admin email as long as the admin has no account yet.
   */
  public boolean isRegistrationOpen() {
    return registrationEnabled || (normalizedAdminEmail().isPresent() && userStore.findByEmail(normalizedAdminEmail().get()).isEmpty());
  }

  public synchronized void register(String email, String displayName, String password) {
    String normalizedEmail = validateEmail(email);
    if (!registrationEnabled && !isAdminEmail(normalizedEmail)) {
      throw new ApiException(Response.Status.FORBIDDEN, "Registration is disabled");
    }
    String name = validateDisplayName(displayName);
    validatePassword(password);

    Optional<UserAccountDto> existing = userStore.findByEmail(normalizedEmail);
    if (existing.isPresent()) {
      UserAccountDto account = existing.get();
      if (account.emailVerified) {
        mailService.sendAccountExistsMail(account.email, account.displayName);
      }
      else {
        sendVerificationMail(account);
      }
      return;
    }

    UserAccountDto account = new UserAccountDto();
    account.id = UUID.randomUUID().toString();
    account.email = normalizedEmail;
    account.displayName = name;
    account.passwordHash = BcryptUtil.bcryptHash(password);
    account.created = Instant.now();

    if (isAdminEmail(normalizedEmail) && !workspaceService.isDefaultWorkspaceAdopted()) {
      // the files of the former single-user installation become the admin's personal workspace
      account.personalWorkspaceId = workspaceService.adoptDefaultWorkspace(account.id).id;
      settingsService.migrateDefaultSettingsTo(account.id);
      log.info("The admin account owns the existing todo files in the todos directory");
    }
    else {
      account.personalWorkspaceId = workspaceService.createPersonalWorkspace(account.id).id;
    }

    userStore.save(account);
    sendVerificationMail(account);
  }

  public void resendVerification(String email) {
    userStore.findByEmail(email).filter(a -> !a.emailVerified).ifPresent(this::sendVerificationMail);
  }

  public synchronized void verifyEmail(String token) {
    String userId = oneTimeTokenService.consume(OneTimeTokenDto.TYPE_VERIFY_EMAIL, token) //
            .orElseThrow(() -> new ApiException(Response.Status.BAD_REQUEST, "The link is invalid or expired"));
    userStore.findById(userId).ifPresent(account -> {
      account.emailVerified = true;
      userStore.save(account);
    });
  }

  /**
   * @return the new session token
   */
  public String login(String email, String password, String deviceLabel) {
    Optional<UserAccountDto> account = userStore.findByEmail(email);
    String hash = account.map(a -> a.passwordHash).orElse(DUMMY_HASH);
    boolean passwordMatches = password != null && BcryptUtil.matches(password, hash);

    if (account.isEmpty() || !passwordMatches) {
      throw new ApiException(Response.Status.UNAUTHORIZED, "Invalid email or password");
    }
    if (!account.get().emailVerified) {
      throw new ApiException(Response.Status.FORBIDDEN, "Please confirm your email address first - we sent you a link");
    }
    return sessionService.createSession(account.get().id, deviceLabel);
  }

  public void forgotPassword(String email) {
    userStore.findByEmail(email).filter(a -> a.emailVerified).ifPresent(account -> {
      String token = oneTimeTokenService.create(OneTimeTokenDto.TYPE_RESET_PASSWORD, account.id, RESET_VALIDITY);
      mailService.sendPasswordResetMail(account.email, account.displayName, token);
    });
  }

  public synchronized void resetPassword(String token, String newPassword) {
    validatePassword(newPassword);
    String userId = oneTimeTokenService.consume(OneTimeTokenDto.TYPE_RESET_PASSWORD, token) //
            .orElseThrow(() -> new ApiException(Response.Status.BAD_REQUEST, "The link is invalid or expired"));
    UserAccountDto account = userStore.findById(userId) //
            .orElseThrow(() -> new ApiException(Response.Status.BAD_REQUEST, "The link is invalid or expired"));

    setPassword(account, newPassword);
  }

  /**
   * Ends all sessions of the user, including the current one.
   */
  public synchronized void changePassword(UserAccountDto account, String currentPassword, String newPassword) {
    checkPassword(account, currentPassword);
    validatePassword(newPassword);
    setPassword(account, newPassword);
  }

  /**
   * Changes the name the other members of shared workspaces see. The sessions stay valid.
   */
  public synchronized UserDto changeDisplayName(UserAccountDto account, String displayName) {
    account.displayName = validateDisplayName(displayName);
    userStore.save(account);
    return toDto(account);
  }

  /**
   * Deletes the account with all workspaces it owns. Members of those workspaces lose access.
   */
  public synchronized void deleteAccount(UserAccountDto account, String password) {
    checkPassword(account, password);
    if (isAdmin(account) && userStore.count() > 1) {
      throw new ApiException(Response.Status.CONFLICT, "The admin account can't be deleted while other accounts exist");
    }

    for (WorkspaceDto ws : workspaceService.workspacesOf(account.id)) {
      boolean owner = ws.members.stream().anyMatch(m -> m.userId.equals(account.id) && WorkspaceDto.ROLE_OWNER.equals(m.role));
      boolean otherOwner = ws.members.stream().anyMatch(m -> !m.userId.equals(account.id) && WorkspaceDto.ROLE_OWNER.equals(m.role));
      if (owner && !otherOwner) {
        // the workspace goes with its only owner; the members lose access
        try {
          workspaceService.deleteWorkspace(ws.id);
        }
        catch (IOException e) {
          throw new ApiException(Response.Status.INTERNAL_SERVER_ERROR, "Failed to delete workspace: " + e.getMessage());
        }
        settingsService.removeWorkspace(ws.members.stream().map(m -> m.userId).filter(id -> !id.equals(account.id)).toList(), ws.id);
      }
      else {
        // another owner keeps the workspace
        workspaceService.removeMember(ws.id, account.id);
      }
    }

    sessionService.deleteAllSessionsOf(account.id);
    oneTimeTokenService.deleteAllOf(account.id);
    settingsService.deleteSettingsOf(account.id);
    userStore.delete(account.id);
  }

  private void setPassword(UserAccountDto account, String newPassword) {
    account.passwordHash = BcryptUtil.bcryptHash(newPassword);
    // the reset link proves access to the mailbox
    account.emailVerified = true;
    userStore.save(account);
    sessionService.deleteAllSessionsOf(account.id);
  }

  private void checkPassword(UserAccountDto account, String password) {
    if (password == null || !BcryptUtil.matches(password, account.passwordHash)) {
      throw new ApiException(Response.Status.FORBIDDEN, "The password is wrong");
    }
  }

  private void sendVerificationMail(UserAccountDto account) {
    String token = oneTimeTokenService.create(OneTimeTokenDto.TYPE_VERIFY_EMAIL, account.id, VERIFICATION_VALIDITY);
    mailService.sendVerificationMail(account.email, account.displayName, token);
  }

  private boolean isAdminEmail(String email) {
    return email != null && normalizedAdminEmail().map(admin -> admin.equals(UserStore.normalizeEmail(email))).orElse(false);
  }

  private Optional<String> normalizedAdminEmail() {
    return adminEmail.map(UserStore::normalizeEmail).filter(e -> !e.isEmpty());
  }

  private static String validateEmail(String email) {
    String normalized = UserStore.normalizeEmail(email);
    if (normalized == null || normalized.length() > 254 || !EMAIL_PATTERN.matcher(normalized).matches()) {
      throw new ApiException(Response.Status.BAD_REQUEST, "Please enter a valid email address");
    }
    return normalized;
  }

  private static String validateDisplayName(String displayName) {
    String name = displayName == null ? "" : displayName.trim();
    if (name.isEmpty() || name.length() > 100) {
      throw new ApiException(Response.Status.BAD_REQUEST, "Please enter a name (at most 100 characters)");
    }
    return name;
  }

  private static void validatePassword(String password) {
    if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
      throw new ApiException(Response.Status.BAD_REQUEST, "The password needs at least " + MIN_PASSWORD_LENGTH + " characters");
    }
    if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_PASSWORD_LENGTH) {
      throw new ApiException(Response.Status.BAD_REQUEST, "The password must not be longer than " + MAX_PASSWORD_LENGTH + " bytes");
    }
  }
}
