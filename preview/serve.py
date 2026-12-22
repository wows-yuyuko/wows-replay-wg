#!/usr/bin/env python3
"""wows-replay-wg shipdata preview 的静态服务器（只用标准库）。

在仓库根目录起一个 http.server（127.0.0.1），这样页面可以 fetch ../out/ 下的 JSON。

用法:
    python preview/serve.py            # http://127.0.0.1:8000/preview/
    python preview/serve.py 8080
"""
import http.server
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def main():
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8000
    os.chdir(ROOT)
    handler = http.server.SimpleHTTPRequestHandler
    with http.server.ThreadingHTTPServer(("127.0.0.1", port), handler) as httpd:
        print(f"shipdata preview: http://127.0.0.1:{port}/preview/")
        print("Ctrl+C 结束")
        try:
            httpd.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
