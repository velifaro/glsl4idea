package glslplugin.settings;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.application.PathMacros;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.ToolbarDecorator;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBTextField;
import com.intellij.ui.table.TableView;
import com.intellij.util.ui.ColumnInfo;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.ListTableModel;
import glslplugin.lang.elements.preprocessor.GLSLIncludeResolver;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import java.awt.BorderLayout;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;

public final class GLSLIncludeAliasesConfigurable implements Configurable {
    private static final Pattern ALIAS_NAME = Pattern.compile("\\$[A-Za-z_][A-Za-z0-9_]*\\$");

    private final Project project;
    private ListTableModel<Alias> model;
    private JBCheckBox buildMacros;

    public GLSLIncludeAliasesConfigurable(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public String getDisplayName() {
        return "GLSL Include Paths";
    }

    @Override
    public JComponent createComponent() {
        model = new ListTableModel<>(
                column("Name", Alias::name),
                column("Value", Alias::value),
                column("Expanded Path", alias -> expandedPath(alias.value())));
        TableView<Alias> table = new TableView<>(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        buildMacros = new JBCheckBox("Recognize $NAME macros supplied by the build");
        reset();

        JPanel aliasesPanel = ToolbarDecorator.createDecorator(table)
                .disableUpDownActions()
                .setAddAction(button -> editAlias(table, -1))
                .setEditAction(button -> {
                    int selected = table.getSelectedRow();
                    if (selected >= 0) editAlias(table, table.convertRowIndexToModel(selected));
                })
                .setRemoveAction(button -> {
                    int selected = table.getSelectedRow();
                    if (selected >= 0) model.removeRow(table.convertRowIndexToModel(selected));
                })
                .createPanel();

        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        panel.add(buildMacros, BorderLayout.NORTH);
        panel.add(aliasesPanel, BorderLayout.CENTER);
        return panel;
    }

    private void editAlias(TableView<Alias> table, int row) {
        Alias initial = row < 0 ? new Alias("", "") : model.getItem(row);
        AliasDialog dialog = new AliasDialog(initial, row);
        if (!dialog.showAndGet()) return;

        if (row < 0) {
            row = model.getRowCount();
            model.addRow(dialog.alias());
        } else {
            List<Alias> aliases = new ArrayList<>(model.getItems());
            aliases.set(row, dialog.alias());
            model.setItems(aliases);
        }
        int viewRow = table.convertRowIndexToView(row);
        table.setRowSelectionInterval(viewRow, viewRow);
    }

    @Override
    public boolean isModified() {
        if (model == null) return false;

        GLSLIncludeAliases settings = GLSLIncludeAliases.getInstance(project);
        return !readAliases().equals(settings.getAliases())
                || buildMacros.isSelected() != settings.isBuildMacrosEnabled();
    }

    @Override
    public void apply() {
        if (!isModified()) return;

        GLSLIncludeAliases settings = GLSLIncludeAliases.getInstance(project);
        settings.setAliases(readAliases());
        settings.setBuildMacrosEnabled(buildMacros.isSelected());
        DaemonCodeAnalyzer.getInstance(project).restart();
    }

    @Override
    public void reset() {
        if (model == null) return;
        GLSLIncludeAliases settings = GLSLIncludeAliases.getInstance(project);
        buildMacros.setSelected(settings.isBuildMacrosEnabled());
        List<Alias> aliases = settings.getAliases().entrySet().stream()
                .map(entry -> new Alias(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparing(Alias::name))
                .toList();
        model.setItems(new ArrayList<>(aliases));
    }

    @Override
    public void disposeUIResources() {
        model = null;
        buildMacros = null;
    }

    private Map<String, String> readAliases() {
        Map<String, String> aliases = new LinkedHashMap<>();
        for (Alias alias : model.getItems()) {
            aliases.put(alias.name(), alias.value());
        }
        return aliases;
    }

    private String expandedPath(String value) {
        return value.isBlank() ? "" : Objects.requireNonNullElse(
                GLSLIncludeResolver.expandAliasDirectory(project, value), value);
    }

    private static ColumnInfo<Alias, String> column(String title, Function<Alias, String> value) {
        return new ColumnInfo<>(title) {
            @Override
            public String valueOf(Alias alias) {
                return value.apply(alias);
            }
        };
    }

    private record Alias(String name, String value) {}

    private final class AliasDialog extends DialogWrapper {
        private final JBTextField name = new JBTextField(34);
        private final JBTextField value = new JBTextField(34);
        private final JBTextField preview = new JBTextField(34);
        private final int row;

        AliasDialog(Alias initial, int row) {
            super(project);
            this.row = row;
            setTitle(row < 0 ? "Add GLSL Include Alias" : "Edit GLSL Include Alias");
            name.setText(initial.name());
            value.setText(initial.value());
            preview.setEditable(false);
            preview.setText(expandedPath(initial.value()));
            value.getDocument().addDocumentListener(new DocumentAdapter() {
                @Override
                protected void textChanged(@NotNull DocumentEvent event) {
                    preview.setText(expandedPath(value.getText().strip()));
                    preview.setCaretPosition(0);
                }
            });
            init();
        }

        @Override
        protected JComponent createCenterPanel() {
            JButton insertVariable = new JButton("Insert Path Variable");
            insertVariable.addActionListener(event -> showPathVariables(insertVariable));
            JPanel valuePanel = new JPanel(new BorderLayout(6, 0));
            valuePanel.add(value, BorderLayout.CENTER);
            valuePanel.add(insertVariable, BorderLayout.EAST);

            return FormBuilder.createFormBuilder()
                    .addLabeledComponent("Name", name)
                    .addLabeledComponent("Value", valuePanel)
                    .addLabeledComponent("Expanded path", preview)
                    .getPanel();
        }

        @Override
        public JComponent getPreferredFocusedComponent() {
            return name;
        }

        @Override
        protected @Nullable ValidationInfo doValidate() {
            Alias alias = alias();
            if (!ALIAS_NAME.matcher(alias.name()).matches()) {
                return new ValidationInfo("Enter a name surrounded by dollar signs, for example $res$.", name);
            }
            if (alias.value().isEmpty()) return new ValidationInfo("Enter a directory path.", value);
            for (int i = 0; i < model.getRowCount(); i++) {
                if (i != row && alias.name().equals(model.getItem(i).name())) {
                    return new ValidationInfo("This alias is already defined.", name);
                }
            }
            return null;
        }

        private Alias alias() {
            return new Alias(name.getText().strip(), value.getText().strip());
        }

        private void showPathVariables(JComponent anchor) {
            var names = new TreeSet<>(PathMacros.getInstance().getUserMacroNames());
            names.add("PROJECT_DIR");
            names.add("USER_HOME");
            var variables = names.stream().map(name -> "$" + name + "$").toList();
            JBPopupFactory.getInstance().createPopupChooserBuilder(variables)
                    .setTitle("CLion Path Variables")
                    .setItemChosenCallback(macro -> {
                        value.replaceSelection(macro);
                        value.requestFocusInWindow();
                    })
                    .createPopup()
                    .showUnderneathOf(anchor);
        }
    }
}
