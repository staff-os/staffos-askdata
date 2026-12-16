"""仅在本机回环地址提供演示，禁用外部模型。"""
import os

import uvicorn

if __name__ == "__main__":
    os.environ["ASK_MODE"] = "demo"
    os.environ.pop("ASK_MODEL_URL", None)
    uvicorn.run("app:app", host="127.0.0.1", port=23947, access_log=False)
