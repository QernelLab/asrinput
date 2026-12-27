# All build tools for the app. Nothing has to be installed on the host.
# Use it through docker/run.sh.
FROM eclipse-temurin:21-jdk-noble

RUN apt-get update \
 && apt-get install -y --no-install-recommends build-essential curl ca-certificates git patch python3 unzip file \
 && rm -rf /var/lib/apt/lists/*

# Same user id as on the host, so that build results belong to you.
ARG UID=1000
ARG GID=1000
RUN if getent passwd "$UID" > /dev/null; then userdel -r "$(getent passwd "$UID" | cut -d: -f1)"; fi \
 && (getent group "$GID" > /dev/null || groupadd -g "$GID" builder) \
 && useradd -m -u "$UID" -g "$GID" builder \
 && mkdir -p /opt/android /opt/rust /work \
 && chown -R "$UID:$GID" /opt/android /opt/rust /work
USER builder

ENV ANDROID_HOME=/opt/android \
    ANDROID_NDK_HOME=/opt/android/ndk/28.2.13676358 \
    RUSTUP_HOME=/opt/rust/rustup \
    CARGO_HOME=/opt/rust/cargo \
    GRADLE_USER_HOME=/home/builder/.gradle \
    PATH=/opt/rust/cargo/bin:/opt/android/cmdline-tools/latest/bin:/opt/android/platform-tools:/opt/java/openjdk/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin

# Android command line tools
RUN cd /tmp \
 && curl -fsSLo tools.zip https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip \
 && echo "004febf4fc1c08a429c3a8bb9811ce5b48c69652  tools.zip" | sha1sum -c - \
 && mkdir -p "$ANDROID_HOME/cmdline-tools" \
 && unzip -q tools.zip -d "$ANDROID_HOME/cmdline-tools" \
 && mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest" \
 && rm tools.zip

# Building this image accepts the Android SDK licences.
RUN (yes || true) | sdkmanager --licenses > /dev/null \
 && sdkmanager --install "platform-tools" "platforms;android-37.2" "build-tools;37.0.0" "build-tools;36.0.0" "cmake;3.22.1" > /dev/null
RUN sdkmanager --install "ndk;28.2.13676358" > /dev/null

# Rust, for tinyasr
RUN cd /tmp \
 && curl -fsSLO https://static.rust-lang.org/rustup/archive/1.29.4/x86_64-unknown-linux-gnu/rustup-init \
 && curl -fsSL https://static.rust-lang.org/rustup/archive/1.29.4/x86_64-unknown-linux-gnu/rustup-init.sha256 | sed 's# \*.*#  rustup-init#' | sha256sum -c - \
 && chmod +x rustup-init \
 && ./rustup-init -y --no-modify-path --profile minimal --default-toolchain 1.101.0 \
      --target aarch64-linux-android --target x86_64-linux-android \
 && rm rustup-init \
 && cargo install --locked --jobs 2 cargo-ndk@4.1.2 \
 && rm -rf "$CARGO_HOME/registry"

# Docker gives new named volumes the owner of these folders.
RUN mkdir -p /home/builder/.gradle "$CARGO_HOME/registry"
WORKDIR /work
