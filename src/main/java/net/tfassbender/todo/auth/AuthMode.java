package net.tfassbender.todo.auth;

/**
 * Value of todo.auth.mode.
 */
public enum AuthMode {
  /**
   * No login: one implicit user, the todos.path directory is the only workspace (the behaviour of version 2).
   */
  NONE,
  /**
   * Email and password login with per-user data.
   */
  USERS
}
