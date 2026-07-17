const DEBUG_URL = process.env.SHOPEE_EDGE_DEBUG_URL || "http://127.0.0.1:9223";
const PAGE_URL = process.env.SHOPEE_AFFILIATE_PAGE_URL || "";

const pages = await fetch(`${DEBUG_URL}/json/list`).then((response) => response.json());
const page = pages.find((candidate) =>
  candidate.type === "page" && (PAGE_URL
    ? candidate.url.startsWith(PAGE_URL)
    : candidate.url.includes("affiliate.shopee.vn")));

if (!page) {
  throw new Error("Không tìm thấy trang Shopee Affiliate đang mở");
}

const expression = `JSON.stringify({
  title: document.title,
  url: location.href,
  headings: [...document.querySelectorAll("h1,h2,h3,[role=heading]")]
    .map((element) => element.innerText.trim()).filter(Boolean).slice(0, 50),
  links: [...document.querySelectorAll("a[href]")]
    .map((anchor) => ({ text: anchor.innerText.trim(), href: anchor.href }))
    .filter((item) => item.text).slice(0, 100),
  buttons: [...document.querySelectorAll("button")]
    .map((button) => button.innerText.trim()).filter(Boolean).slice(0, 50),
  fields: [...document.querySelectorAll("input,textarea")]
    .map((field, index) => ({
      index,
      tag: field.tagName.toLowerCase(),
      type: field.type || "",
      value: field.value || "",
      placeholder: field.placeholder || "",
      ariaLabel: field.getAttribute("aria-label") || "",
      parentHtml: (field.parentElement?.parentElement?.outerHTML || "").slice(0, 3000)
    })),
  jsonLdCount: document.querySelectorAll('script[type="application/ld+json"]').length,
  jsonLd: [...document.querySelectorAll('script[type="application/ld+json"]')]
    .map((element) => element.textContent).slice(0, 5),
  productJsonLd: [...document.querySelectorAll('script[type="application/ld+json"]')]
    .map((element) => { try { return JSON.parse(element.textContent); } catch { return null; } })
    .find((item) => item && item["@type"] === "Product") || null,
  priceLines: document.body.innerText.split("\\n").map((line) => line.trim())
    .filter((line) => /(?:₫|VND)/i.test(line)).slice(0, 30),
  resources: [...new Set(performance.getEntriesByType("resource")
    .map((entry) => {
      try {
        const resourceUrl = new URL(entry.name);
        return resourceUrl.origin + resourceUrl.pathname;
      } catch {
        return null;
      }
    }).filter(Boolean))]
})`;

const socket = new WebSocket(page.webSocketDebuggerUrl);
const timeout = setTimeout(() => {
  socket.close();
  throw new Error("Hết thời gian đọc Shopee Affiliate Dashboard");
}, 8_000);

socket.addEventListener("open", () => {
  socket.send(JSON.stringify({
    id: 1,
    method: "Runtime.evaluate",
    params: { expression, returnByValue: true }
  }));
});

socket.addEventListener("message", (event) => {
  const message = JSON.parse(event.data);
  if (message.id !== 1) return;

  clearTimeout(timeout);
  if (message.result?.exceptionDetails) {
    throw new Error("Không đọc được nội dung Dashboard");
  }

  console.log(message.result.result.value);
  socket.close();
});
