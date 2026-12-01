package glslplugin.settings;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.project.Project;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class GLSLIncludeAliasesConfigurable implements Configurable {
    private static final Pattern ALIAS_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private final Project project;
    private JBTextArea editor;

    public GLSLIncludeAliasesConfigurable(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public String getDisplayName() {
        return "GLSL Include Paths";
    }

    @Override
    public JComponent createComponent() {
        editor = new JBTextArea(8, 48);
        JBLabel label = new JBLabel("One alias per line, for example $shared$ = $PROJECT_DIR$/shaders/shared");
        label.setLabelFor(editor);

        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        panel.add(label, BorderLayout.NORTH);
        panel.add(new JBScrollPane(editor), BorderLayout.CENTER);
        reset();
        return panel;
    }

    @Override
    public boolean isModified() {
        if (editor == null) return false;
        try {
            return !readAliases().equals(GLSLIncludeAliases.getInstance(project).getAliases());
        } catch (ConfigurationException ignored) {
            return true;
        }
    }

    @Override
    public void apply() throws ConfigurationException {
        if (editor == null) return;
        Map<String, String> aliases = readAliases();
        GLSLIncludeAliases settings = GLSLIncludeAliases.getInstance(project);
        if (!aliases.equals(settings.getAliases())) {
            settings.setAliases(aliases);
            DaemonCodeAnalyzer.getInstance(project).restart();
        }
    }

    @Override
    public void reset() {
        if (editor == null) return;
        editor.setText(GLSLIncludeAliases.getInstance(project).getAliases().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> "$" + entry.getKey() + "$ = " + entry.getValue())
                .collect(Collectors.joining("\n")));
    }

    @Override
    public void disposeUIResources() {
        editor = null;
    }

    private Map<String, String> readAliases() throws ConfigurationException {
        Map<String, String> aliases = new LinkedHashMap<>();
        String[] lines = editor.getText().split("\\R");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty()) continue;

            int separator = line.indexOf('=');
            String name = separator < 0 ? "" : line.substring(0, separator).strip();
            String path = separator < 0 ? "" : line.substring(separator + 1).strip();
            if (name.length() >= 2 && name.startsWith("$") && name.endsWith("$")) {
                name = name.substring(1, name.length() - 1);
            }
            if (!ALIAS_NAME.matcher(name).matches() || path.isEmpty()) {
                throw new ConfigurationException("Line " + (i + 1) + " must contain a valid alias and a path, for example $shared$ = $PROJECT_DIR$/shaders/shared.");
            }
            if (aliases.putIfAbsent(name, path) != null) {
                throw new ConfigurationException("Alias '" + name + "' is defined more than once.");
            }
        }
        return aliases;
    }
}
