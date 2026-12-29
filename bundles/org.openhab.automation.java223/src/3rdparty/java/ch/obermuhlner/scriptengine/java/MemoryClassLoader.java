package ch.obermuhlner.scriptengine.java;

import java.net.*;
import java.security.*;
import java.security.cert.Certificate;
import java.util.Map;

/**
 * A {@link ClassLoader} that loads classes from memory.
 */
public class MemoryClassLoader extends ClassLoader {

    /**
     * URL used to identify the {@link CodeSource} of the {@link ProtectionDomain} used by this class loader.
     * This is useful to identify classes loaded by this class loader in a policy file.
     * <pre>
grant codeBase "jrt:/ch.obermuhlner.scriptengine.java/memory-class" {
    permission java.lang.RuntimePermission "exitVM";
};
     * </pre>
     */
    public static final String MEMORY_CLASS_URL = "http://ch.obermuhlner/ch.obermuhlner.scriptengine.java/memory-class";

    private final ProtectionDomain protectionDomain;
    private final Map<String, byte[]> mapClassBytes;

    /**
     * Creates a {@link MemoryClassLoader}.
     *
     * @param mapClassBytes the map of class names to compiled classes
     * @param parent the parent {@link ClassLoader}
     */
    public MemoryClassLoader(Map<String, byte[]> mapClassBytes, ClassLoader parent) {
        super(parent);
        this.mapClassBytes = mapClassBytes;

        try {
            // JAVA223 modification: new Url(...) deprecated, replacing with URI and toURL
            URL url = new java.net.URI(MEMORY_CLASS_URL).toURL();
            CodeSource codeSource = new CodeSource(url, (Certificate[]) null);
            protectionDomain = new ProtectionDomain(codeSource, null, this, new Principal[0]);
        } catch (MalformedURLException | URISyntaxException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Loads a class, looking it up in the in-memory classes first, then delegating to the parent class loader.
     *
     * <p>
     * A class already defined by this loader is returned as is: defining it a second time would fail with
     * {@link LinkageError} ("attempted duplicate class definition"). This happens as soon as the class has been
     * resolved implicitly by the JVM (which goes through this method) and is then looked up again explicitly.
     */
    // JAVA223 modification: return the already loaded class, and synchronize the check/definition
    @Override
    public Class<?> loadClass(String name) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            Class<?> loadedClass = findLoadedClass(name);
            if (loadedClass != null) {
                return loadedClass;
            }

            byte[] bytes = mapClassBytes.get(name);
            if (bytes == null) {
                return super.loadClass(name);
            }

            return defineClass(name, bytes, 0, bytes.length, protectionDomain);
        }
    }

    // JAVA223 modification: new method
    public boolean isLoadedClass(String className) {
        return mapClassBytes.containsKey(className);
    }
}
