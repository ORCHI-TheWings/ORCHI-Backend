# ORCI AI 악보 인식 워커

Python 3.12와 uv로 실행하는 악보 인식 프로젝트다. 기존 Spring Boot 애플리케이션과 워커는 각각 실행한다.

## 로컬 실행

`ai/`에서 실행한다. `uv sync`는 이 폴더에 `.venv`를 만들고 `uv.lock`의 버전을 설치한다. [uv 프로젝트 가이드](https://docs.astral.sh/uv/guides/projects/)

```powershell
uv sync --locked
uv run --locked orci-ai --help
uv run --locked --env-file .env orci-ai preprocess .\score.png .\output\restored.png
uv run --locked --env-file .env orci-ai recognize .\score.png --output-dir .\output
```

`.env.example`의 항목을 로컬 `.env`에 설정한다. `ORCI_AUDIVERIS_EXECUTABLE`에는 Audiveris 경로를 지정한다. PATH에 `Audiveris`가 있으면 그 이름으로도 실행된다. Windows에서는 콘솔 실행 파일을 사용한다. `ORCI_REAL_ESRGAN_EXECUTABLE`은 `models/`와 함께 압축을 푼 Real-ESRGAN 실행 파일 경로다. 이 값이 비어 있으면 양방향 필터로 전처리한다. [Audiveris 설치](https://audiveris.github.io/audiveris/_pages/tutorials/install/binaries/) · [Real-ESRGAN 실행 파일](https://github.com/xinntao/Real-ESRGAN#portable-executable-files-ncnn)

입력은 JPEG·PNG 한 장이다. `recognize`의 출력은 `score.musicxml`와 `metadata.json`이다. 환경 파일이 필요 없는 양방향 필터 단독 실행은 `uv run --locked orci-ai preprocess`에 입력과 출력 경로를 전달한다.

## AWS 워커

요청 큐와 결과 큐는 서로 다른 SQS Standard 큐다. S3 버킷과 큐를 생성한 뒤 환경 파일에 URL과 버킷 이름을 지정한다. 워커는 AWS SDK의 기본 자격 증명 체인과 리전을 사용한다. [Boto3 자격 증명](https://docs.aws.amazon.com/boto3/latest/guide/credentials.html)

```powershell
uv run --locked --env-file .env orci-ai worker
uv run --locked --env-file .env orci-ai worker --once
```

`--once`는 한 번 폴링하고 처리 결과에 따라 종료한다. `--timeout`은 엔진 하나에 허용하는 초 단위 제한이다. 앱과 Spring Boot가 이어받을 메시지는 [큐와 결과 계약](../docs/ai/02-queue-contract.md)을 참고한다.

## 검증

```powershell
uv run --locked ruff check src tests
uv run --locked ruff format --check src tests
uv run --locked mypy src tests
uv run --locked python -m unittest discover -s tests
```

- [AI 파이프라인과 서버 경계](../docs/ai/01-pipeline.md)
- [실시간 연주 판정](../docs/ai/03-on-device-feedback.md)
