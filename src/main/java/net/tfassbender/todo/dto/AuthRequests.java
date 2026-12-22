package net.tfassbender.todo.dto;

/**
 * Request bodies of the /auth endpoints.
 */
public final class AuthRequests {

  private AuthRequests() {}

  public static class Register {

    public String email;
    public String displayName;
    public String password;
  }

  public static class Login {

    public String email;
    public String password;
    /**
     * Optional, e.g. "Pixel 8" - shown in a later session list.
     */
    public String deviceLabel;
  }

  public static class Email {

    public String email;
  }

  public static class Token {

    public String token;
  }

  public static class ResetPassword {

    public String token;
    public String password;
  }

  public static class ChangePassword {

    public String currentPassword;
    public String newPassword;
  }

  public static class DisplayName {

    public String displayName;
  }

  public static class Password {

    public String password;
  }
}
