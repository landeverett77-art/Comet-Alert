FROM eclipse-temurin:17-jdk-jammy AS build

ENV ANDROID_SDK_ROOT=/opt/android-sdk
ENV ANDROID_HOME=/opt/android-sdk
ENV PATH="${ANDROID_SDK_ROOT}/cmdline-tools/latest/bin:${ANDROID_SDK_ROOT}/platform-tools:${PATH}"

RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates curl unzip git \
    && rm -rf /var/lib/apt/lists/*

RUN mkdir -p "${ANDROID_SDK_ROOT}/cmdline-tools" \
    && curl -fsSL https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -o /tmp/android-tools.zip \
    && unzip -q /tmp/android-tools.zip -d "${ANDROID_SDK_ROOT}/cmdline-tools" \
    && mv "${ANDROID_SDK_ROOT}/cmdline-tools/cmdline-tools" "${ANDROID_SDK_ROOT}/cmdline-tools/latest" \
    && rm /tmp/android-tools.zip

RUN yes | sdkmanager --sdk_root="${ANDROID_SDK_ROOT}" --licenses >/dev/null \
    && sdkmanager --sdk_root="${ANDROID_SDK_ROOT}" \
       "platform-tools" "platforms;android-34" "build-tools;34.0.0"

WORKDIR /workspace
COPY . .
ARG MAPS_API_KEY=
RUN chmod +x gradlew && ./gradlew clean assembleDebug -PMAPS_API_KEY="$MAPS_API_KEY"

FROM eclipse-temurin:17-jre-jammy AS export
COPY --from=build /workspace/app/build/outputs/apk/debug/app-debug.apk /app-debug.apk
ENTRYPOINT ["/bin/sh", "-c", "mkdir -p /output && cp /app-debug.apk /output/comet-alert-debug.apk && test -s /output/comet-alert-debug.apk"]
