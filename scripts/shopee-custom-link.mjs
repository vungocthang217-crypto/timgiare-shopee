import { connectSingleShopeeTab } from "./shopee-single-tab.mjs";

const DEBUG_URL = process.env.SHOPEE_EDGE_DEBUG_URL || "http://127.0.0.1:9223";
const productUrl = process.env.SHOPEE_PRODUCT_URL || "";
if (!productUrl.startsWith("https://shopee.vn/")) {
  throw new Error("Thiếu SHOPEE_PRODUCT_URL hợp lệ");
}

const session = await connectSingleShopeeTab(DEBUG_URL);
const { evaluate } = session;
try {
  await session.navigate("https://affiliate.shopee.vn/offer/custom_link");
  let pageReady = false;
  for (let attempt = 0; attempt < 48 && !pageReady; attempt++) {
    const loggedOut = await evaluate(`location.pathname.includes("/buyer/login")`);
    if (loggedOut) throw new Error("Phiên Shopee đã đăng xuất; hãy đăng nhập lại Edge");
    pageReady = await evaluate(`Boolean(document.querySelector("textarea"))`);
    if (!pageReady) await new Promise((resolve) => setTimeout(resolve, 250));
  }
  if (!pageReady) throw new Error("Trang Custom Link chưa tải xong");

  const encodedUrl = JSON.stringify(productUrl);
  const filled = await evaluate(`(() => {
    const field = document.querySelector("textarea");
    if (!field) return false;
    const setter = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value").set;
    setter.call(field, "");
    field.dispatchEvent(new Event("input", { bubbles: true }));
    field.dispatchEvent(new Event("change", { bubbles: true }));
    setter.call(field, ${encodedUrl});
    field.dispatchEvent(new Event("input", { bubbles: true }));
    field.dispatchEvent(new Event("change", { bubbles: true }));
    return field.value === ${encodedUrl};
  })()`);
  if (!filled) throw new Error("Không điền được link sản phẩm vào Shopee");

  await new Promise((resolve) => setTimeout(resolve, 500));
  const clicked = await evaluate(`(() => {
    const button = [...document.querySelectorAll("button")]
      .find((candidate) => candidate.innerText.trim() === "Lấy link");
    if (!button || button.disabled) return false;
    button.click();
    return true;
  })()`);
  if (!clicked) throw new Error("Nút Lấy link chưa sẵn sàng");

  let shortUrl = "";
  for (let attempt = 0; attempt < 40 && !shortUrl; attempt++) {
    await new Promise((resolve) => setTimeout(resolve, 250));
    const loggedOut = await evaluate(`location.pathname.includes("/buyer/login")`);
    if (loggedOut) throw new Error("Phiên Shopee đã đăng xuất; hãy đăng nhập lại Edge");
    shortUrl = await evaluate(`(() => {
      const values = [...document.querySelectorAll("input,textarea")]
        .map((field) => field.value.trim());
      return values.find((value) =>
        /^https:\\/\\/s\\.shopee\\.vn\\/[A-Za-z0-9]+$/.test(value)) || "";
    })()`);
  }
  if (!shortUrl) throw new Error("Shopee chưa trả về link ngắn");
  console.log(JSON.stringify({ shortUrl }));
} finally {
  await session.close();
}
