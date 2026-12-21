package net.tfassbender.todo.dto;

import java.time.Instant;

/**
 * A login session as stored in .users/sessions.json. Only the SHA-256 hash of the token is stored.
 */
public class SessionDto {

  public String tokenHash;
  public String userId;
  public Instant createdAt;
  public Instant lastUsed;
  public String deviceLabel;
}
