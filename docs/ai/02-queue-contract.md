# 악보 인식 큐와 결과 계약

아래는 이번 워커에서 읽고 쓰는 버전 1 계약이다. Spring Boot에서 작업을 발행하고 결과를 반영할 때 사용한다.

## 요청 큐

```json
{
  "schemaVersion": 1,
  "jobId": "job-105",
  "versionId": "version-7",
  "userId": "user-2",
  "groupId": "group-4",
  "source": {
    "bucket": "orci-score-input",
    "key": "scores/version-7/original.png",
    "s3VersionId": "optional-s3-object-version"
  }
}
```

- `jobId`는 논리 작업마다 유일하고 재전달 사이에 유지된다. `versionId`는 악보 버전 ID다. `s3VersionId`는 선택적 S3 객체 버전 ID다. 버전 ID를 생략하면 덮어쓰지 않는 원본 키로 등록한다.
- 워커는 설정된 입력 버킷의 객체를 읽는다. API에서 사용자·그룹·악보의 접근 권한을 검증한 요청만 큐에 발행한다.
- 계약은 JPEG·PNG 한 장을 처리한다. PDF와 여러 장의 악보를 하나로 합치는 작업은 입력 계약을 별도로 확정한다.

## 결과 큐와 저장 형태

```json
{
  "schemaVersion": 1,
  "jobId": "job-105",
  "versionId": "version-7",
  "status": "succeeded",
  "musicXml": {
    "bucket": "orci-score-result",
    "key": "recognition/version-7/job-105/score.musicxml"
  },
  "metadata": {
    "bucket": "orci-score-result",
    "key": "recognition/version-7/job-105/metadata.json"
  }
}
```

메타데이터에는 MusicXML 버전, 곡 제목, 파트 수와 `scoreAudioOffsetMs`가 있다. 현재 오디오와의 정렬 값은 `null`로 보존한다. 값이 없을 때 앱이 0ms로 간주하지 않도록 API에서도 구분한다.

```json
{
  "schemaVersion": 1,
  "jobId": "job-105",
  "versionId": "version-7",
  "status": "failed",
  "errorCode": "invalid_image"
}
```

지원하지 않는 이미지에는 `invalid_image`, 입력 버킷이 다르면 `invalid_source`를 발행한다. 검증할 수 없는 메시지와 엔진·네트워크 오류는 요청 큐에 남겨 재전달 또는 DLQ 정책으로 처리한다. Spring Boot에서 DLQ의 작업을 실패로 확정하는 처리가 필요하다.

## 중복 처리와 권한

- MusicXML은 고정 객체 키와 S3 조건부 쓰기로 저장한다. 재전달 시 요청 해시가 같은 결과를 재사용한다. 결과 이벤트 발행이 성공한 다음 요청 메시지를 삭제한다.
- SQS Standard 큐와 발행 후 삭제 실패는 결과 중복을 허용한다. API는 `jobId`와 `versionId`를 확인해 같은 작업의 상태를 중복 반영하지 않는다. [SQS 전달 특성](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/standard-queues-at-least-once-delivery.html) · [S3 조건부 쓰기](https://docs.aws.amazon.com/AmazonS3/latest/userguide/conditional-writes.html)
- 워커 실행 역할은 입력 객체 읽기, 결과 객체 읽기·쓰기, 요청 큐 수신·삭제, 결과 큐 발행 권한이 필요하다. 결과가 없는 키의 S3 404 확인을 위해 결과 버킷의 해당 범위 조회 권한도 필요하다. 업로드·다운로드 URL 발급은 API가 맡는다.
