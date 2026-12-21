package net.tfassbender.todo.analyzer;

import com.fasterxml.jackson.databind.ObjectMapper;
import net.tfassbender.todo.dto.LineTypesDto;
import net.tfassbender.todo.dto.TodoFileDto;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Classifies the lines of a todo file and picks the file's icon (important &gt; question &gt; todo &gt; done).
 * <p>
 * The rules come from line-types.json - the single definition that the web frontend and the Android app load from
 * GET /api/v1/line-types, so the prefixes are not implemented separately in each client.
 */
public class TodoFileAnalyzer {

  public static final String TYPE_IMPORTANT = "important";
  public static final String TYPE_QUESTION = "question";
  public static final String TYPE_TODO = "todo";

  private enum TodoIcon {
    TODO("icon_todo_small.png"), //
    DONE("icon_done_small.png"), //
    QUESTION("icon_question_small.png"), //
    IMPORTANT("icon_important_small.png");

    public final String iconPath;

    TodoIcon(String iconPath) {
      this.iconPath = iconPath;
    }
  }

  private record CompiledRule(String type, Pattern pattern) {}

  private static final LineTypesDto LINE_TYPES = loadLineTypes();
  private static final List<CompiledRule> RULES = LINE_TYPES.rules.stream() //
          .map(rule -> new CompiledRule(rule.type, Pattern.compile(rule.pattern))) //
          .toList();

  private TodoFileAnalyzer() {}

  /**
   * @return the rules as defined in line-types.json
   */
  public static LineTypesDto getLineTypes() {
    return LINE_TYPES;
  }

  public static TodoFileDto addIcon(TodoFileDto todoFileDto) {
    Set<String> lineTypes = todoFileDto.content.lines().map(TodoFileAnalyzer::determineLineType).collect(Collectors.toSet());
    if (lineTypes.contains(TYPE_IMPORTANT)) {
      todoFileDto.icon = TodoIcon.IMPORTANT.iconPath;
    }
    else if (lineTypes.contains(TYPE_QUESTION)) {
      todoFileDto.icon = TodoIcon.QUESTION.iconPath;
    }
    else if (lineTypes.contains(TYPE_TODO)) {
      todoFileDto.icon = TodoIcon.TODO.iconPath;
    }
    else {
      todoFileDto.icon = TodoIcon.DONE.iconPath;
    }

    return todoFileDto;
  }

  public static String determineLineType(String line) {
    if (line == null || line.isBlank()) {
      return LINE_TYPES.emptyType;
    }
    for (CompiledRule rule : RULES) {
      // find(), not matches(): the patterns are anchored with ^ and only describe the line's start, like in JavaScript
      if (rule.pattern().matcher(line).find()) {
        return rule.type();
      }
    }
    return LINE_TYPES.defaultType;
  }

  private static LineTypesDto loadLineTypes() {
    try (InputStream in = TodoFileAnalyzer.class.getResourceAsStream("/line-types.json")) {
      if (in == null) {
        throw new IllegalStateException("line-types.json is missing on the classpath");
      }
      return new ObjectMapper().readValue(in, LineTypesDto.class);
    }
    catch (IOException e) {
      throw new UncheckedIOException("Failed to read line-types.json", e);
    }
  }
}
