package dev.ondolithj.board;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 첨부 파일 자리(2-E2 스펙 6.2·6.5, S-17). 사진과 같은 뿌리 ondolithj.upload-dir 아래 attachments/YYYY/MM(UTC 달)이다. 새로 만드는
 * 폴더 단계만 0700 이고(이미 있는 폴더는 그대로 — 1-C3 과 같다), 임시 파일은 같은 폴더에 0600 이라 원자 이동이 된다.
 * <p>
 * ponytail: POSIX 가 아닌 파일시스템(Windows)에서는 권한 속성이 UnsupportedOperationException 으로 500 이다 — 배포 대상은 Linux.
 */
@Component
final class AttachmentFiles {

	private static final Logger log = LoggerFactory.getLogger(AttachmentFiles.class);

	private static final FileAttribute<Set<PosixFilePermission>> DIR = PosixFilePermissions
		.asFileAttribute(PosixFilePermissions.fromString("rwx------"));

	private static final FileAttribute<Set<PosixFilePermission>> FILE = PosixFilePermissions
		.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

	private final Path uploadDir;

	private final long minFree;

	AttachmentFiles(@Value("${ondolithj.upload-dir}") Path uploadDir,
			@Value("${ondolithj.media.min-free:1073741824}") long minFree) {
		this.uploadDir = uploadDir.normalize();
		this.minFree = minFree;
	}

	/** 오늘(UTC) 달 폴더. 없던 단계는 0700 으로 생긴다. */
	Path monthDir() throws IOException {
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		return Files.createDirectories(
				uploadDir.resolve(String.format("attachments/%04d/%02d", today.getYear(), today.getMonthValue())), DIR);
	}

	/** 사진과 같은 디스크·같은 키(ondolithj.media.min-free). */
	boolean lowOnSpace(Path dir) throws IOException {
		return Files.getFileStore(dir).getUsableSpace() < minFree;
	}

	Path temp(Path dir) throws IOException {
		return Files.createTempFile(dir, ".up-", ".tmp", FILE);
	}

	/** uploadDir 기준 상대 경로(stored_path). */
	String stored(Path file) {
		return uploadDir.relativize(file).toString();
	}

	/** stored_path 의 파일. CHECK 와 겹 둘 — 열 값이 어떻게든 바뀌어도 업로드 폴더 밖은 열지 않는다(사진 서빙과 같다). */
	Optional<Path> resolve(String storedPath) {
		Path file = uploadDir.resolve(storedPath).normalize();
		return file.startsWith(uploadDir) ? Optional.of(file) : Optional.empty();
	}

	/**
	 * DB 삭제가 커밋된 뒤 파일 실물을 지운다(스펙 6.5, BQ24). 실패해도 던지지 않고 stored_path 만 담은 WARN 한 줄이다(S-18) — DB 는 되돌리지
	 * 않는다. 파일 이름은 로그에 남기지 않는다.
	 */
	void remove(Collection<String> storedPaths) {
		for (String stored : storedPaths) {
			try {
				Optional<Path> file = resolve(stored);
				if (file.isPresent()) {
					Files.deleteIfExists(file.get());
				}
			}
			catch (IOException e) {
				log.warn("첨부 파일을 지우지 못했습니다: {}", stored);
			}
		}
	}
}
