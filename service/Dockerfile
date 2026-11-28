# The web app: built once here, then served by the API.
FROM node:24-alpine AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

FROM python:3.12-slim
# ffmpeg decodes clip audio (and HEVC/.mov video from iPhones). MediaPipe's native library links against EGL/GLES
# even when it only runs on the CPU.
RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg curl libegl1 libgles2 \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY requirements.txt .
# MediaPipe pulls in the GUI build of OpenCV, which needs X11/GL libraries this image doesn't have. Swap it back
# for the headless build; both provide the same cv2 module.
RUN pip install --no-cache-dir -r requirements.txt \
    && pip uninstall -y opencv-contrib-python opencv-python \
    && pip install --no-cache-dir --no-deps --force-reinstall opencv-python-headless \
    && python -c "import cv2, mediapipe; from mediapipe.tasks.python.core import mediapipe_c_bindings as b; b.load_raw_library()"
# Same pose model the Android app downloads at build time.
RUN mkdir -p /models && curl -fsSL -o /models/pose_landmarker_full.task \
    https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_full/float16/1/pose_landmarker_full.task
ENV SLAPSHOT_POSE_MODEL=/models/pose_landmarker_full.task \
    SLAPSHOT_DATA_DIR=/data
COPY slapshot_vision ./slapshot_vision
COPY --from=web /web/dist ./web/dist
EXPOSE 8000
# Behind a reverse proxy, trust its X-Forwarded-* headers so the app knows it was reached over HTTPS (sign-in
# cookies are then marked secure) and sees each visitor's address (for the wrong-password limit).
CMD ["uvicorn", "slapshot_vision.api:app", "--host", "0.0.0.0", "--port", "8000", "--proxy-headers", "--forwarded-allow-ips", "*"]
