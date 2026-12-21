package net.tfassbender.todo.dto;

import java.time.Instant;

/**
 * A single-use token for email verification or password reset, stored hashed in .users/tokens.json.
 */
public class OneTimeTokenDto {

  public static final String TYPE_VERIFY_EMAIL = "verify-email";
  public static final String TYPE_RESET_PASSWORD = "reset-password";

  public String tokenHash;
  public String type;
  public String userId;
  public Instant expiresAt;
}
