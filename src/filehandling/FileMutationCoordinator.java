package filehandling;

import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

public final class FileMutationCoordinator {
    private static final ConcurrentHashMap<Path, ReentrantLock> LOCKS = new ConcurrentHashMap<>();

    private FileMutationCoordinator() {}

    public static ReentrantLock lockFor(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        return LOCKS.computeIfAbsent(normalized, ignored -> new ReentrantLock(true));
    }
}
