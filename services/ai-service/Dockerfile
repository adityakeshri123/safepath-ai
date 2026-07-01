# SafePath AI · Risk Service — Phase 1 image (bakes a REAL trained model).
FROM python:3.11-slim

# Sensible Python defaults for containers.
ENV PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1

WORKDIR /app

# Install deps first for better layer caching (network is available at BUILD).
COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

# App + training code + curated black-spot source.
COPY app/ ./app/
COPY training/ ./training/

# Train the model at BUILD time so the image ships a real XGBoost artifact.
# Produces: models/risk-xgb.ubj, feature_schema.json, metrics.json,
# precomputed_risk.parquet. No network is used during training.
RUN python -m training.train

EXPOSE 8000

# Liveness check hitting /health (uses stdlib urllib — no extra deps).
HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
    CMD python -c "import urllib.request,sys; sys.exit(0 if urllib.request.urlopen('http://localhost:8000/health').status==200 else 1)"

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
