package com.thewings.orci.common.error;

import java.net.URI;
import java.util.Locale;
import org.springframework.http.HttpStatus;

/**
 * Every domain rejection reason of the API, the values of the {@code code} extension member.
 *
 * <p>The problem type of a code is {@code https://orchi.fun/problems/<code in kebab case>}, for
 * example {@code https://orchi.fun/problems/draft-already-open}. {@link #EMAIL_ALREADY_REGISTERED},
 * {@link #INVALID_REFRESH_TOKEN}, {@link #UPLOAD_LIMIT_EXCEEDED} and {@link #ALREADY_MEMBER} are
 * not named by the specification; this application chose them.
 */
public enum ApiErrorCode implements ProblemCode {

  // 401
  /** Login or password change with a wrong email or password; never tells which one was wrong. */
  INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 맞지 않습니다"),
  /** A valid access token of an account that is no longer active. */
  ACCOUNT_WITHDRAWN(HttpStatus.UNAUTHORIZED, "탈퇴한 계정입니다"),
  /** A revoked, expired or unknown refresh token. */
  INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "refresh 토큰이 유효하지 않습니다"),

  // 400
  /** An identifier in the body does not belong to the same version, score or tree. */
  INVALID_REFERENCE(HttpStatus.BAD_REQUEST, "요청의 참조가 맞지 않습니다"),
  /** Practice times break session start ≤ run start &lt; run end ≤ session end. */
  TIMESTAMP_ORDER(HttpStatus.BAD_REQUEST, "시각의 순서가 맞지 않습니다"),
  /** A practice time is further in the future than the allowed tolerance. */
  TIMESTAMP_IN_FUTURE(HttpStatus.BAD_REQUEST, "허용치를 넘는 미래 시각입니다"),
  /** The object key was not issued for this version and requester. */
  UNKNOWN_UPLOAD(HttpStatus.BAD_REQUEST, "발급하지 않은 업로드입니다"),
  /** The uploaded object is missing or does not match the declared type or size. */
  UPLOAD_MISMATCH(HttpStatus.BAD_REQUEST, "업로드한 파일이 요청과 다릅니다"),
  /** The upload request exceeds the configured count, type or size limits. */
  UPLOAD_LIMIT_EXCEEDED(HttpStatus.BAD_REQUEST, "업로드 제한을 넘었습니다"),
  /** The request body is not an image that can be decoded. */
  INVALID_IMAGE(HttpStatus.BAD_REQUEST, "이미지로 읽을 수 없습니다"),

  // 503
  /** Title recognition is switched off or the AI server did not answer in time. */
  TITLE_RECOGNITION_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "지금은 제목을 읽을 수 없습니다"),

  // 409
  /** Another account already uses this email. */
  EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT, "이미 가입한 이메일입니다"),
  /** The user already has an active membership in the same tree. */
  ALREADY_MEMBER(HttpStatus.CONFLICT, "이미 이 악단의 구성원입니다"),
  /** A personal group takes neither members nor sub-groups. */
  PERSONAL_GROUP(HttpStatus.CONFLICT, "개인 그룹에는 구성원이나 하위 그룹을 추가할 수 없습니다"),
  /** A LEADER must hand over the role before leaving or moving. */
  LEADER_SUCCESSOR_REQUIRED(HttpStatus.CONFLICT, "후임 LEADER를 먼저 지정해야 합니다"),
  /** The only member of a group must delete the group instead of leaving it. */
  USE_DELETE_GROUP(HttpStatus.CONFLICT, "1인 그룹은 그룹 삭제로 정리해야 합니다"),
  /** The current LEADER still has an open draft. */
  LEADER_HAS_OPEN_DRAFT(HttpStatus.CONFLICT, "현 LEADER가 작성한 열린 초안이 있습니다"),
  /** The group still has subgroups. */
  GROUP_HAS_SUBGROUPS(HttpStatus.CONFLICT, "하위 그룹이 있습니다"),
  /** The group has members other than the caller. */
  GROUP_HAS_OTHER_MEMBERS(HttpStatus.CONFLICT, "다른 구성원이 있습니다"),
  /** Another user's open draft remains in the group. */
  FOREIGN_DRAFT_OPEN(HttpStatus.CONFLICT, "다른 사용자의 열린 초안이 있습니다"),
  /** Another part of the score already has this name. */
  PART_NAME_DUPLICATED(HttpStatus.CONFLICT, "이 악보에 같은 이름의 파트가 있습니다"),
  /** The score already has a version, so a first version cannot be created. */
  VERSION_ALREADY_EXISTS(HttpStatus.CONFLICT, "이미 버전이 있는 악보입니다"),
  /**
   * The score already has an open draft; extensions {@code draftCreatedBy}, {@code draftCreatedAt}.
   */
  DRAFT_ALREADY_OPEN(HttpStatus.CONFLICT, "다른 편집자의 초안이 열려 있습니다"),
  /** The version is not a draft. */
  NOT_DRAFT(HttpStatus.CONFLICT, "초안 버전이 아닙니다"),
  /** The base version is no longer the active version. */
  STALE_BASE_VERSION(HttpStatus.CONFLICT, "기준 버전이 현재 활성 버전과 다릅니다"),
  /** Files are already registered for the version. */
  FILES_ALREADY_REGISTERED(HttpStatus.CONFLICT, "이미 파일이 등록된 버전입니다"),
  /** Files cannot be registered for a derived version. */
  DERIVED_VERSION(HttpStatus.CONFLICT, "파생 버전에는 파일을 등록할 수 없습니다"),
  /** The version is not ready for this operation yet. */
  VERSION_NOT_READY(HttpStatus.CONFLICT, "버전이 아직 준비되지 않았습니다"),
  /** The element is not a {@code SYMBOL} element. */
  NOT_SYMBOL(HttpStatus.CONFLICT, "SYMBOL 요소가 아닙니다"),
  /** A {@code PRIVATE} annotation on a version that is not active. */
  NOT_ACTIVE(HttpStatus.CONFLICT, "활성 버전이 아닙니다"),
  /** The same session ID arrived with a different body. */
  SESSION_ID_CONFLICT(HttpStatus.CONFLICT, "같은 세션 ID로 다른 내용이 왔습니다"),
  /** A new session refers to a version that is not active. */
  VERSION_NOT_ACTIVE(HttpStatus.CONFLICT, "세션의 버전이 활성 버전이 아닙니다"),
  /** The same run number arrived with a different body. */
  RUN_CONFLICT(HttpStatus.CONFLICT, "같은 회차 번호로 다른 내용이 왔습니다"),
  /** A new run arrived for a closed session. */
  SESSION_CLOSED(HttpStatus.CONFLICT, "세션이 이미 닫혔습니다");

  /** Prefix of every problem type URI of a domain code. */
  public static final String TYPE_PREFIX = "https://orchi.fun/problems/";

  private final HttpStatus status;
  private final String title;
  private final URI type;

  ApiErrorCode(HttpStatus status, String title) {
    this.status = status;
    this.title = title;
    this.type = URI.create(TYPE_PREFIX + name().toLowerCase(Locale.ROOT).replace('_', '-'));
  }

  @Override
  public HttpStatus status() {
    return status;
  }

  @Override
  public String title() {
    return title;
  }

  @Override
  public URI type() {
    return type;
  }

  @Override
  public String code() {
    return name();
  }
}
