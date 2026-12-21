package net.tfassbender.todo.dto;

import java.time.Instant;

/**
 * An account as stored in .users/users.json. Never sent to clients (it holds the password hash), see {@link UserDto}.
 */
public class UserAccountDto {

  public String id;
  public String email;
  public String displayName;
  public String passwordHash;
  public boolean emailVerified;
  public Instant created;
  // no stored role: the admin is the account with the email of todo.admin.email (see AccountService.isAdmin)
  /**
   * Id of the user's personal workspace.
   */
  public String personalWorkspaceId;
}
