FROM python:3.12-slim
WORKDIR /opt/bridge
COPY requirements.txt .
RUN python -m pip install --no-cache-dir --only-binary=:all: -r requirements.txt && python -m pip check
COPY bridge.py smoke.py ./
USER 65532:65532
ENTRYPOINT ["python", "-B", "bridge.py"]
CMD ["serve"]
