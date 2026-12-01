package glslplugin.settings;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.openapi.util.SimpleModificationTracker;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.Map;

@Service(Service.Level.PROJECT)
@State(name = "GLSLIncludeAliases", storages = @Storage(value = "glslIncludeAliases.xml", usePathMacroManager = false))
public final class GLSLIncludeAliases implements PersistentStateComponent<GLSLIncludeAliases.Settings>, ModificationTracker {
    public static final class Settings {
        public Map<String, String> aliases = new LinkedHashMap<>();
        public boolean buildMacrosEnabled;
    }

    private final SimpleModificationTracker modificationTracker = new SimpleModificationTracker();
    private volatile Map<String, String> aliases = Map.of();
    private volatile boolean buildMacrosEnabled;

    public static @NotNull GLSLIncludeAliases getInstance(@NotNull Project project) {
        return project.getService(GLSLIncludeAliases.class);
    }

    public @NotNull Map<String, String> getAliases() {
        return aliases;
    }

    public void setAliases(@NotNull Map<String, String> aliases) {
        Map<String, String> normalized = new LinkedHashMap<>();
        aliases.forEach((name, path) -> {
            if (name.startsWith("$") && name.endsWith("$")) {
                normalized.put(name, path);
            } else {
                normalized.putIfAbsent("$" + name + "$", path);
            }
        });
        if (!this.aliases.equals(normalized)) {
            this.aliases = Map.copyOf(normalized);
            modificationTracker.incModificationCount();
        }
    }

    public boolean isBuildMacrosEnabled() {
        return buildMacrosEnabled;
    }

    public void setBuildMacrosEnabled(boolean enabled) {
        if (buildMacrosEnabled != enabled) {
            buildMacrosEnabled = enabled;
            modificationTracker.incModificationCount();
        }
    }

    @Override
    public long getModificationCount() {
        return modificationTracker.getModificationCount();
    }

    @Override
    public @NotNull Settings getState() {
        Settings state = new Settings();
        state.aliases.putAll(aliases);
        state.buildMacrosEnabled = buildMacrosEnabled;
        return state;
    }

    @Override
    public void loadState(@NotNull Settings state) {
        setAliases(state.aliases);
        setBuildMacrosEnabled(state.buildMacrosEnabled);
    }
}
