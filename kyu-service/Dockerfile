FROM python:3.11-slim

WORKDIR /app

# Install dependencies (prefer CPU-only PyTorch wheels to keep image lean)
COPY requirements.txt .
RUN pip install --no-cache-dir \
    --extra-index-url https://download.pytorch.org/whl/cpu \
    -r requirements.txt

# Copy application code and artifacts
COPY main.py .
COPY artifacts/ ./artifacts/

ENV ARTIFACTS_DIR=/app/artifacts

EXPOSE 8001

CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8001"]