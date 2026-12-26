package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.jar.JarFile;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;

class PaperCompatibilityTest {
    @Test
    void databaseClassesLoadFromThePluginJar() throws Exception {
        var archive = java.nio.file.Path.of(System.getProperty("pluginJar")).toRealPath();
        for (Class<?> type : java.util.List.of(ServerUtilitiesPlugin.class, DataStore.class,
                Sqlite.class, Sqlite.Row.class, Sqlite.Update.class)) {
            var source = type.getProtectionDomain().getCodeSource().getLocation();
            assertEquals(archive, java.nio.file.Path.of(source.toURI()).toRealPath(), type.getName());
        }
    }

    @Test
    void packagedPluginLinksAgainstSelectedApi() throws Exception {
        try (var jar = new JarFile(System.getProperty("pluginJar"))) {
            var descriptor = new PluginDescriptionFile(jar.getInputStream(jar.getJarEntry("plugin.yml")));
            assertEquals("26.1", descriptor.getAPIVersion());
            assertEquals(ServerUtilitiesPlugin.class.getName(), descriptor.getMain());
            for (var entry : jar.stream().filter(e -> e.getName().endsWith(".class")).toList()) {
                var model = ClassFile.of().parse(jar.getInputStream(entry).readAllBytes());
                for (var constant : model.constantPool()) {
                    if (constant instanceof MemberRefEntry ref) {
                        checkReference(ref);
                    }
                }
            }
        }
    }

    // Check JVM descriptors too, since an API can change return types without changing method names.
    private void checkReference(MemberRefEntry ref) throws ReflectiveOperationException {
        String owner = ref.owner().asInternalName().replace('/', '.');
        if (!owner.startsWith("org.bukkit.") && !owner.startsWith("io.papermc.")
                && !owner.startsWith("net.kyori.") && !owner.startsWith("net.md_5.")) {
            return;
        }
        Class<?> type = Class.forName(owner, false, getClass().getClassLoader());
        String name = ref.name().stringValue();
        String descriptor = ref.type().stringValue();
        String reference = owner + "." + name + descriptor;
        if (ref instanceof FieldRefEntry) {
            assertEquals(descriptor, type.getField(name).getType().descriptorString(), reference);
        } else if (name.equals("<init>")) {
            type.getDeclaredConstructor(MethodType.fromMethodDescriptorString(descriptor, getClass().getClassLoader()).parameterArray());
        } else {
            var methods = Arrays.stream(type.getMethods());
            if (type.isInterface()) {
                methods = java.util.stream.Stream.concat(methods, Arrays.stream(Object.class.getMethods()));
            }
            assertTrue(methods.anyMatch(method ->
                method.getName().equals(name) && MethodType.methodType(method.getReturnType(), method.getParameterTypes())
                    .descriptorString().equals(descriptor)), reference);
        }
    }
}
