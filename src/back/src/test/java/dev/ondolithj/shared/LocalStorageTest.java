package dev.ondolithj.shared;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;

/** 저장소 경계의 로컬 구현(6-F1). 키는 stored_path 그대로이고, 폴더 밖으로 풀리는 키는 열지도 지우지도 옮기지도 않는다. */
class LocalStorageTest {

	static final String KEY = "media/2026/12/a";

	@TempDir
	Path tmp;

	Path root;

	Path dir;

	LocalStorage storage;

	@BeforeEach
	void setUp() throws Exception {
		root = Files.createDirectory(tmp.resolve("uploads"));
		dir = Files.createDirectories(root.resolve("media/2026/12"));
		storage = new LocalStorage(root);
	}

	Path temp(String content) throws Exception {
		Path t = Files.createTempFile(dir, ".up-", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
		return Files.writeString(t, content);
	}

	@Test
	void put_은_임시_파일을_키_자리로_옮기고_권한을_그대로_둔다() throws Exception {
		Path t = temp("사진");
		storage.put(KEY, t);
		assertThat(t).doesNotExist();
		assertThat(dir.resolve("a")).hasContent("사진");
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("a")))).isEqualTo("rw-------");
	}

	@Test
	void put_은_폴더_밖_키를_받지_않는다() throws Exception {
		Path t = temp("사진");
		assertThatThrownBy(() -> storage.put("../outside", t)).isInstanceOf(IllegalArgumentException.class);
		assertThat(t).exists();
		assertThat(tmp.resolve("outside")).doesNotExist();
	}

	@Test
	void get_은_파일의_Resource_이고_없거나_폴더이거나_폴더_밖이면_빈_값() throws Exception {
		Files.writeString(dir.resolve("a"), "사진");
		Files.writeString(tmp.resolve("outside"), "밖");
		Resource r = storage.get(KEY).orElseThrow();
		assertThat(r.getContentAsByteArray()).isEqualTo("사진".getBytes(UTF_8));
		assertThat(r.contentLength()).isEqualTo("사진".getBytes(UTF_8).length);
		assertThat(storage.get("media/2026/12/none")).isEmpty();
		assertThat(storage.get("media/2026/12")).isEmpty();
		assertThat(storage.get("../outside")).isEmpty();
		assertThat(storage.get("media/../../outside")).isEmpty();
		// 정규화하지 않은 루트로 만들어도 같은 판정이다
		assertThat(new LocalStorage(root.resolve(".")).get(KEY)).isPresent();
	}

	@Test
	void delete_는_지우고_없으면_조용하며_폴더_밖은_건드리지_않는다() throws Exception {
		Files.writeString(dir.resolve("a"), "사진");
		Files.writeString(tmp.resolve("outside"), "밖");
		storage.delete(KEY);
		assertThat(dir.resolve("a")).doesNotExist();
		storage.delete(KEY);
		storage.delete("../outside");
		assertThat(tmp.resolve("outside")).exists();
	}

	@Test
	void delete_는_지울_수_없으면_던진다() throws Exception {
		Files.writeString(dir.resolve("a"), "사진");
		Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-x------"));
		try {
			assertThatThrownBy(() -> storage.delete(KEY)).isInstanceOf(AccessDeniedException.class);
			assertThat(dir.resolve("a")).exists();
		}
		finally {
			Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
		}
	}
}
