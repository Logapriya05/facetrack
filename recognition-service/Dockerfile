FROM python:3.10-slim
WORKDIR /srv
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY app ./app
# Model artifacts (/models) and face samples (/dataset) are mounted volumes, never baked into the image.
ENV MODEL_DIR=/models DATASET_DIR=/dataset
RUN useradd --system --no-create-home svc
USER svc
EXPOSE 8000
CMD ["uvicorn", "app.main:app_factory", "--factory", "--host", "0.0.0.0", "--port", "8000"]
