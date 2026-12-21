package net.tfassbender.todo.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * The rules that classify the lines of a todo file, from line-types.json. Served by GET /api/v1/line-types, so the
 * web frontend and the Android app use the same rules as the backend.
 */
public class LineTypesDto {

  public String description;
  /**
   * Ordered: the first matching rule wins.
   */
  public List<Rule> rules = new ArrayList<>();
  /**
   * Type of a line that no rule matches.
   */
  public String defaultType;
  /**
   * Type of an empty or whitespace-only line.
   */
  public String emptyType;
  /**
   * Lines with their expected type - every client tests its implementation against them.
   */
  public List<Example> examples = new ArrayList<>();

  public static class Rule {

    public String type;
    /**
     * A regex that behaves the same in Java, JavaScript and Kotlin (anchors, \s, escaped characters).
     */
    public String pattern;
    /**
     * What a client writes after the indentation to give a line this type, e.g. "! ".
     */
    public String prefix;
    /**
     * CSS class of the web editor for this type.
     */
    public String cssClass;
  }

  public static class Example {

    public String line;
    public String type;
  }
}
