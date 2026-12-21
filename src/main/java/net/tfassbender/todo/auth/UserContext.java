package net.tfassbender.todo.auth;

import jakarta.enterprise.context.RequestScoped;
import net.tfassbender.todo.dto.UserAccountDto;
import net.tfassbender.todo.workspace.WorkspaceService;

/**
 * The user of the current request, set by the AuthenticationFilter. Resources and services ask this instead of
 * reading todos.path, so they work the same in both auth modes.
 */
@RequestScoped
public class UserContext {

  private UserAccountDto account;
  private String sessionToken;

  /**
   * @return the logged-in account, or null in auth mode "none" and on public endpoints
   */
  public UserAccountDto getAccount() {
    return account;
  }

  public String getSessionToken() {
    return sessionToken;
  }

  public void setAuthenticated(UserAccountDto account, String sessionToken) {
    this.account = account;
    this.sessionToken = sessionToken;
  }

  /**
   * @return the user id, or null for the implicit user of auth mode "none"
   */
  public String getUserId() {
    return account == null ? null : account.id;
  }

  /**
   * @return the workspace that /todos works on: the user's personal one, or the default workspace in mode "none"
   */
  public String getPersonalWorkspaceId() {
    return account == null ? WorkspaceService.DEFAULT_ID : account.personalWorkspaceId;
  }
}
