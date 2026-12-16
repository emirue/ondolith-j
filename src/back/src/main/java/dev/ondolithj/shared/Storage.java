package dev.ondolithj.shared;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import org.springframework.core.io.Resource;

/**
 * 업로드 바이트의 저장소 경계(6-F1). 키는 행의 stored_path 그대로이고 썸네일은 부르는 쪽이 「-thumb」을 붙인다. 형식 검사·임시 파일·디스크 여유는
 * 경계 밖(업로드 폴더의 달 폴더)에서 하고, 다 지난 파일만 넘긴다. 헤더·권한·404 문구도 부르는 쪽 몫이다. 빈은 {@link FileStorage} 하나다(업로드 폴더 + A-210 의 버킷).
 */
public interface Storage {

	/** 검증을 마친 임시 파일을 key 자리에 둔다. 남은 임시 파일은 부르는 쪽 finally 가 지운다. */
	void put(String key, Path file) throws IOException;

	/** key 의 바이트. 없으면 빈 값이다(있는지 확인 겸). Range 는 Spring 이 이 Resource 위에서 처리한다 — contentLength 를 알아야 206 이 된다. */
	Optional<Resource> get(String key);

	/** 지운다. 없으면 조용하다. 실패는 던지고, 로그·응답은 부르는 쪽이 정한다. */
	void delete(String key) throws IOException;
}
