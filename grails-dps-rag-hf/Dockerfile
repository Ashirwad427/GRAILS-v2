FROM python:3.11-slim

WORKDIR /app

# Install dependencies (CPU-only PyTorch to keep the image lean)
COPY requirements.txt .
RUN pip install --no-cache-dir \
    --extra-index-url https://download.pytorch.org/whl/cpu \
    -r requirements.txt

# Copy application code and legal source text
COPY app/ ./app/
COPY data/ ./data/
COPY scripts/ ./scripts/

# Create empty mount point for the external FAISS index
RUN mkdir -p /app/index

EXPOSE 8002

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8002"]