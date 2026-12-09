FROM debian:trixie-slim

RUN apt-get update && apt-get install -y --no-install-recommends \
    adb ca-certificates curl libgl1 libx11-6 libxext6 libxfixes3 libxi6 libxrandr2 \
    novnc websockify x11-utils x11vnc xvfb \
    && rm -rf /var/lib/apt/lists/*

RUN curl --fail --silent --show-error --location \
    https://github.com/Genymobile/scrcpy/releases/download/v3.3.1/scrcpy-linux-x86_64-v3.3.1.tar.gz \
    -o /tmp/scrcpy.tar.gz \
    && echo 'bbfe54c6b178adafeaffbbfbbc1548a74486553170c63e63bdd41863ad123422  /tmp/scrcpy.tar.gz' | sha256sum -c \
    && mkdir /opt/scrcpy \
    && tar -xzf /tmp/scrcpy.tar.gz --strip-components=1 -C /opt/scrcpy \
    && rm /tmp/scrcpy.tar.gz \
    && useradd --create-home support

COPY --chmod=755 run.sh /usr/local/bin/run-scrcpy-pilot
COPY session.py /opt/scrcpy/session.py
ENV HOME=/tmp/scrcpy-home
USER support
ENTRYPOINT ["/usr/local/bin/run-scrcpy-pilot"]
