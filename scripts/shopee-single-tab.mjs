const sleep = (milliseconds) => new Promise((resolve) => setTimeout(resolve, milliseconds));

async function listPages(debugUrl) {
  const response = await fetch(`${debugUrl}/json/list`);
  if (!response.ok) throw new Error("Không kết nối được Edge điều khiển Shopee");
  return (await response.json()).filter((candidate) =>
    candidate.type === "page" && candidate.webSocketDebuggerUrl);
}

async function closeOtherPages(debugUrl, retainedPageId) {
  const pages = await listPages(debugUrl).catch(() => []);
  await Promise.all(pages
    .filter((candidate) => candidate.id !== retainedPageId)
    .map((candidate) => fetch(`${debugUrl}/json/close/${candidate.id}`, {
      method: "PUT"
    }).catch(() => null)));
}

export async function connectSingleShopeeTab(debugUrl) {
  const pages = await listPages(debugUrl);
  let page = pages.find((candidate) =>
    candidate.url.startsWith("https://affiliate.shopee.vn/")) || pages[0];

  if (!page) {
    page = await fetch(`${debugUrl}/json/new?${encodeURIComponent("about:blank")}`, {
      method: "PUT"
    }).then((response) => response.json());
  }
  await closeOtherPages(debugUrl, page.id);

  const socket = new WebSocket(page.webSocketDebuggerUrl);
  const pending = new Map();
  let nextId = 1;
  socket.addEventListener("message", (event) => {
    const message = JSON.parse(event.data);
    const request = pending.get(message.id);
    if (!request) return;
    pending.delete(message.id);
    if (message.error || message.result?.exceptionDetails) {
      request.reject(new Error("Edge không thực thi được thao tác trên trang Shopee"));
    } else {
      request.resolve(message.result);
    }
  });
  await new Promise((resolve, reject) => {
    socket.addEventListener("open", resolve, { once: true });
    socket.addEventListener("error", reject, { once: true });
  });

  function command(method, params = {}) {
    const id = nextId++;
    return new Promise((resolve, reject) => {
      pending.set(id, { resolve, reject });
      socket.send(JSON.stringify({ id, method, params }));
    });
  }

  async function evaluate(expression) {
    const result = await command("Runtime.evaluate", {
      expression,
      returnByValue: true,
      awaitPromise: true
    });
    return result?.result?.value;
  }

  async function navigate(url) {
    const target = new URL(url);
    const navigation = await command("Page.navigate", { url });
    if (navigation?.errorText) {
      throw new Error("Edge không mở được trang Shopee cần truy xuất");
    }
    await sleep(250);
    for (let attempt = 0; attempt < 80; attempt++) {
      const ready = await evaluate(`(() => {
        const atTarget = location.origin === ${JSON.stringify(target.origin)} &&
          location.pathname === ${JSON.stringify(target.pathname)};
        return atTarget && (document.readyState === "interactive" ||
          document.readyState === "complete");
      })()`)
        .catch(() => false);
      if (ready) return;
      await sleep(250);
    }
    throw new Error("Trang Shopee tải quá thời gian chờ");
  }

  async function close() {
    await closeOtherPages(debugUrl, page.id);
    socket.close();
  }

  async function insertText(value) {
    await command("Input.insertText", { text: value });
  }

  async function pressEnter() {
    await command("Input.dispatchKeyEvent", {
      type: "rawKeyDown", key: "Enter", code: "Enter", windowsVirtualKeyCode: 13
    });
    await command("Input.dispatchKeyEvent", {
      type: "keyUp", key: "Enter", code: "Enter", windowsVirtualKeyCode: 13
    });
  }

  return { evaluate, navigate, insertText, pressEnter, close };
}
