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
EXPOSE 8000
CMD ["uvicorn", "slapshot_vision.api:app", "--host", "0.0.0.0", "--port", "8000"]
