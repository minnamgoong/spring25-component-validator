# Spring 2.5 Static Validator (`spring25-validator`)

Spring 2.5.x (non-Boot, JDK 7) 환경에서 **Spring Context 로드 전(WAR 패키징 직후 또는 Gradle 빌드 중)**에 `@Controller` + `@RequestMapping`의 **Bean 중복 등록, URL 겹침, URL 없음**을 정적 분석으로 사전 감지하는 독립 실행형 `.jar` 도구입니다.

- **실행 런타임**: JDK 8 이상 (JDK 8, 11, 17, 21 호환, Java 8 바이트코드로 컴파일됨)
- **분석 대상**: JDK 7 이하/이상으로 컴파일된 `.war`, Exploded WAR, 또는 Gradle `classes` + `WEB-INF` 디렉터리 (클래스 로딩 없이 ASM으로 바이트코드 직접 분석)

---

## 1. 다운로드 또는 직접 빌드

### 바로 다운로드 (빌드 불필요)
- [spring25-validator-1.0.0.jar 다운로드](https://raw.githubusercontent.com/minnamgoong/spring25-component-validator/main/dist/spring25-validator-1.0.0.jar) (`dist/spring25-validator-1.0.0.jar`, 283 KB 단일 Fat-JAR)

```bash
curl -fSL -o spring25-validator-1.0.0.jar \
  https://raw.githubusercontent.com/minnamgoong/spring25-component-validator/main/dist/spring25-validator-1.0.0.jar
```

### 소스에서 직접 빌드
```bash
mvn clean package
```

생성 산출물: `target/spring25-validator-1.0.0.jar` (단일 Fat-JAR, 외부 라이브러리 설치 불필요)

---

## 2. CLI 단독 실행

```bash
# 1) 패키징된 WAR 검증 (가장 권장)
java -jar spring25-validator-1.0.0.jar --war /path/to/build/libs/app.war

# 2) 설정 파일 + JUnit/JSON 리포트 함께 생성
java -jar spring25-validator-1.0.0.jar \
  --war /path/to/build/libs/app.war \
  --config ./validator.yml \
  --format console,json,junit \
  --json-out ./build/reports/spring-validator.json \
  --junit-out ./build/reports/spring-validator.xml

# 3) Gradle 빌드 중 WAR 압축 전 빠른 검사
java -jar spring25-validator-1.0.0.jar \
  --classes-dir ./build/classes/java/main \
  --web-inf ./src/main/webapp/WEB-INF

# 4) 기존 레거시 프로젝트에 점진적 도입 (Baseline 생성 후 신규 오류만 차단)
java -jar spring25-validator-1.0.0.jar --war app.war --generate-baseline ./config/validator-baseline.json
java -jar spring25-validator-1.0.0.jar --war app.war --baseline ./config/validator-baseline.json
```

### 종료 코드 (Exit Code)
- `0`: 통과 (ERROR 없음)
- `1`: 검증 실패 (ERROR 발견, 또는 `--fail-on-warn` 옵션 시 WARN 발견)
- `2`: 인자 오류 또는 파일 I/O 오류

---

## 3. 타깃 프로젝트 Gradle 연동 (`build.gradle`)

생성된 `spring25-validator-1.0.0.jar`를 타깃 프로젝트의 `tools/` 폴더에 두고 아래 태스크를 추가합니다.

### 방식 A: `war` 생성 직후 자동 검증 (최종 배포물 기준)
```groovy
task validateSpringWar(type: JavaExec) {
    dependsOn tasks.named('war')
    // 타깃 Gradle 자체가 JDK 7로 실행되는 경우 외부 JDK 8/11 경로 지정:
    // executable = "${System.env.JAVA8_HOME}/bin/java"
    main = 'com.validator.spring25.cli.Main' // Gradle 7+는 mainClass = '...'
    classpath = files('tools/spring25-validator-1.0.0.jar')
    args = [
        '--war', war.archivePath.absolutePath, // Gradle 7+는 war.archiveFile.get().asFile.absolutePath
        '--format', 'console,junit',
        '--junit-out', "$buildDir/reports/spring-validator.xml"
    ]
}

war.finalizedBy validateSpringWar
```

### 방식 B: `classes` 컴파일 직후 빠른 검증 (로컬 개발용)
```groovy
task validateSpringFast(type: JavaExec) {
    dependsOn tasks.named('classes')
    main = 'com.validator.spring25.cli.Main'
    classpath = files('tools/spring25-validator-1.0.0.jar')
    args = [
        '--classes-dir', "$buildDir/classes/java/main",
        '--web-inf', file('src/main/webapp/WEB-INF').absolutePath,
        '--format', 'console'
    ]
}
```

---

## 4. 탐지 규칙 요약

| 코드 | 규칙명 | 기본 심각도 | 설명 |
|---|---|---|---|
| **B001** | `DUPLICATE_BEAN_NAME` | ERROR | 동일 Context 내 Bean 이름 중복 (다른 패키지 동일 클래스명, 명시적 이름 중복 등) |
| **B002** | `ROOT_SERVLET_DOUBLE_SCAN` | ERROR | Root Context와 DispatcherServlet 양쪽에 `@Controller` 이중 등록 |
| **B003** | `INCONSISTENT_STEREOTYPE_NAME` | ERROR | 한 클래스에 여러 스테레오타입 어노테이션이 서로 다른 Bean 이름 지정 |
| **B004** | `DUPLICATE_CLASS_IN_WAR` | WARN | `WEB-INF/classes`와 `WEB-INF/lib/*.jar` 간 동일 FQCN 클래스 중복 |
| **U001** | `CROSS_CONTROLLER_URL_CONFLICT` | ERROR | 서로 다른 `@Controller` 간 동일 URL 매핑 (Spring 2.5에서는 HTTP Method가 달라도 기동 실패) |
| **U002** | `SAME_CONTROLLER_AMBIGUOUS_URL` | ERROR | 같은 `@Controller` 내 동일 URL + HTTP Method/params 중첩 |
| **U003** | `TRAILING_SLASH_SUFFIX_CONFLICT` | WARN | 후행 슬래시(`/a` vs `/a/`) 또는 Spring 2.5 기본 suffix(`/a` vs `/a.json`) 충돌 |
| **U004** | `PATTERN_EQUIVALENT_CONFLICT` | ERROR | 구조적으로 동일한 URI 템플릿 충돌 (`/users/{id}` vs `/users/{userId}`) |
| **U005** | `ANT_WILDCARD_AMBIGUITY` | WARN | 교차하는 Ant 와일드카드 패턴 모호성 (`/api/*/detail` vs `/api/order/*`) |
| **M001** | `CONTROLLER_WITHOUT_URL` | ERROR | `@Controller`에 유효한 URL 매핑이 0개 |
| **M002** | `EMPTY_MAPPING_PATH` | ERROR | `@RequestMapping` 경로 누락 또는 빈 문자열/공백 포함 |
| **M003** | `CLASS_URL_WITHOUT_HANDLER_METHOD` | ERROR | 클래스 `@RequestMapping`은 있으나 `@RequestMapping` 메서드가 0개 |
| **M004** | `UNMAPPED_PUBLIC_METHOD` | WARN | `@Controller` 내 `public` 메서드에 `@RequestMapping` 누락 |
| **M005** | `UNSCANNED_CONTROLLER` | WARN | `@Controller` 클래스가 어떤 `component-scan`에도 매칭되지 않음 |
| **M006** | `MALFORMED_URL_PATTERN` | WARN | URL 공백, 괄호 불일치, 중복 슬래시 등 비정상 문법 |
