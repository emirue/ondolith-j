package dev.ondolithj.shared;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * 업로드 폴더(ondolithj.upload-dir) 구현. 키가 폴더 밖으로 풀리면 열지도 지우지도 옮기지도 않는다 — stored_path CHECK 와 겹 둘이다.
 */
@Component
final class LocalStorage implements Storage {

	private final Path root;

	LocalStorage(@Value("${ondolithj.upload-dir}") Path root) {
		// 「폴더 밖」 판정이 정규화한 폴더로 본다
		this.root = root.normalize();
	}

	/** 임시 파일이 같은 달 폴더에 있어 원자 이동이 된다. 권한(0600)은 임시 파일 그대로다. */
	@Override
	public void put(String key, Path file) throws IOException {
		Files.move(file, inside(key).orElseThrow(() -> new IllegalArgumentException("업로드 폴더 밖의 키")), StandardCopyOption.ATOMIC_MOVE);
	}

	@Override
	public Optional<Resource> get(String key) {
		return inside(key).filter(Files::isRegularFile).<Resource>map(FileSystemResource::new);
	}

	@Override
	public void delete(String key) throws IOException {
		Optional<Path> file = inside(key);
		if (file.isPresent()) {
			Files.deleteIfExists(file.get());
		}
	}

	private Optional<Path> inside(String key) {
		Path file = root.resolve(key).normalize();
		return file.startsWith(root) ? Optional.of(file) : Optional.empty();
	}
}
