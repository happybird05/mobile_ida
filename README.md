# MobileASM

Capstone 기반 **ELF 바이너리 디스어셈블러 안드로이드 앱** (Kotlin + Jetpack Compose + NDK).

ELF 파일(실행 파일, 공유 라이브러리 `.so`, 오브젝트 `.o`)을 열어 헤더·섹션·심볼을 살펴보고, 섹션/함수/임의 주소를 디스어셈블합니다.

## 기능

- **ELF 파서** (순수 Kotlin): ELF32/ELF64, 리틀/빅 엔디안, 프로그램 헤더, 섹션 헤더, `.symtab`/`.dynsym`.
  손상되거나 잘린 파일에도 범위 검사를 하며 예외 없이 경고로 보고합니다.
- **디스어셈블** (Capstone 5.0.9, NDK/JNI): ARM(A32), Thumb, AArch64, x86, x86-64, MIPS32/64, PowerPC/PPC64, RISC-V.
  해석 불가 바이트는 `.byte`로 표시하고 계속 진행합니다.
- **ARM/Thumb 자동 판별**: `$a`/`$t` 매핑 심볼, 함수 심볼의 Thumb 비트, 엔트리 포인트 순으로 판단. 수동 전환도 가능.
- **탐색**: 섹션 탭, 심볼 탭(검색·필터), 엔트리 포인트, `Go to` (16진수 주소 또는 심볼 이름).
- **리스팅**: 함수 라벨, call/jump/ret 색상 구분, 분기 대상 심볼 주석, C++ 심볼 디맹글링, x86 Intel/AT&T 전환, 텍스트 선택/복사.
- 큰 영역은 스크롤에 맞춰 1,500개 단위로 점진 로딩합니다.
- 파일 관리자에서 "연결 프로그램"으로 ELF를 바로 열 수 있습니다.

## 빌드

요구 사항: JDK 17, Android SDK (platform 34), NDK, CMake 3.22.1 (Android Studio SDK Manager에서 설치).

```bash
git clone --recurse-submodules https://github.com/happybird05/mobile_ida.git
cd mobile_ida
./gradlew testDebugUnitTest assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

이미 `--recurse-submodules` 없이 클론했다면 `git submodule update --init`을 실행하세요. Capstone이 없으면 네이티브 빌드가 실패합니다.

Android Studio에서는 이 폴더를 그대로 열면 됩니다.

## 구조

```
app/src/main/
├── cpp/
│   ├── CMakeLists.txt        # Capstone(static) + libmobileasm.so
│   ├── mobileasm.cpp         # JNI: disassemble / capstoneVersion / demangle
│   └── third_party/capstone  # git submodule (tag 5.0.9)
└── java/com/mobileasm/
    ├── elf/                  # ElfParser, ElfFile, 모델 (JNI 의존 없음)
    ├── disasm/               # Arch, NativeDisassembler, Disassembler, InsnClassifier
    └── ui/                   # AppViewModel + Compose 화면
```

- Capstone은 필요한 아키텍처(ARM, ARM64, MIPS, PPC, RISCV, X86)만 빌드합니다. 바꾸려면 `app/src/main/cpp/CMakeLists.txt`를 수정하세요.
- ABI: `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`.
- `Instruction`의 생성자 시그니처는 JNI가 직접 호출하므로 바꾸면 `mobileasm.cpp`와 `proguard-rules.pro`도 함께 수정해야 합니다.

## 한계

- 파일 전체를 메모리에 올립니다 (최대 96 MiB).
- 섹션 헤더가 없는 바이너리는 프로그램 헤더 기준으로만 열 수 있고, `PT_DYNAMIC`을 통한 `.dynsym` 복원은 아직 지원하지 않습니다.
- 정적 분석(제어 흐름 그래프, 상호 참조, 문자열 검색, 16진 뷰)은 아직 없습니다.
- 한 번에 최대 100,000개 명령어까지 표시합니다. 이후는 `Go to`로 이동하세요.

## 라이선스 참고

Capstone은 BSD 3-Clause 라이선스입니다. 이 저장소 자체의 라이선스는 아직 지정하지 않았습니다.
