package net.tfassbender.todo.dto;

/**
 * The public view of an account.
 */
public class UserDto {

  public static final String ROLE_ADMIN = "admin";
  public static final String ROLE_USER = "user";

  public String id;
  public String email;
  public String displayName;
  public String role;

  public static UserDto of(UserAccountDto account, boolean admin) {
    UserDto dto = new UserDto();
    dto.id = account.id;
    dto.email = account.email;
    dto.displayName = account.displayName;
    dto.role = admin ? ROLE_ADMIN : ROLE_USER;
    return dto;
  }
}
