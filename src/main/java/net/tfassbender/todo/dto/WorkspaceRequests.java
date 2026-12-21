package net.tfassbender.todo.dto;

import java.util.List;

/**
 * Request bodies of the workspace, todo and settings endpoints under /api/v1.
 */
public final class WorkspaceRequests {

  private WorkspaceRequests() {}

  public static class Name {

    public String name;
  }

  public static class AddMember {

    public String email;
    public String role;
  }

  public static class Role {

    public String role;
  }

  /**
   * Target of a copy or move. Moving within the same workspace renames the file.
   */
  public static class Target {

    public String targetWorkspace;
    public String targetFilename;
  }

  public static class Hidden {

    public String workspaceId;
    /**
     * Null to hide or show the whole workspace.
     */
    public String filename;
    public boolean hidden;
  }

  public static class View {

    public String view;
  }

  public static class Order {

    public String workspaceId;
    public List<String> filenames;
  }
}
