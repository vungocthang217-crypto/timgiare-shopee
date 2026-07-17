import { connectSingleShopeeTab } from "./shopee-single-tab.mjs";

const DEBUG_URL = process.env.SHOPEE_EDGE_DEBUG_URL || "http://127.0.0.1:9223";
const productUrl = process.env.SHOPEE_PRODUCT_URL || "";
const match = productUrl.match(/-i\.\d+\.(\d+)(?:[/?#]|$)/);
if (!productUrl.startsWith("https://shopee.vn/") || !match) {
  throw new Error("Thiếu SHOPEE_PRODUCT_URL sản phẩm hợp lệ");
}
const itemId = match[1];
const searchQuery = (process.env.SHOPEE_PRODUCT_QUERY || itemId).trim();
const offerUrl = "https://affiliate.shopee.vn/offer/product_offer";

const session = await connectSingleShopeeTab(DEBUG_URL);
const { evaluate } = session;
try {
  await session.navigate(offerUrl);
  let ready = false;
  for (let attempt = 0; attempt < 48 && !ready; attempt++) {
    const loggedOut = await evaluate(`location.pathname.includes("/buyer/login")`);
    if (loggedOut) throw new Error("Phiên Shopee đã đăng xuất; hãy đăng nhập lại Edge");
    ready = await evaluate(`Boolean([...document.querySelectorAll("input")]
      .find((field) => field.placeholder.includes("Tìm kiếm tất cả sản phẩm")))`);
    if (!ready) await new Promise((resolve) => setTimeout(resolve, 250));
  }
  if (!ready) throw new Error("Trang Hoa hồng Sản phẩm chưa tải xong");

  const encodedItemId = JSON.stringify(itemId);
  const encodedSearchQuery = JSON.stringify(searchQuery);
  const focused = await evaluate(`(() => {
    const field = [...document.querySelectorAll("input")]
      .find((candidate) => candidate.placeholder.includes("Tìm kiếm tất cả sản phẩm"));
    if (!field) return false;
    field.focus();
    field.select();
    return true;
  })()`);
  if (!focused) throw new Error("Không chọn được ô tìm kiếm sản phẩm");
  await session.insertText(searchQuery);
  await new Promise((resolve) => setTimeout(resolve, 500));
  const submitted = await evaluate(`(() => {
    const field = [...document.querySelectorAll("input")]
      .find((candidate) => candidate.placeholder.includes("Tìm kiếm tất cả sản phẩm"));
    if (!field || field.value !== ${encodedSearchQuery}) return false;
    const searchButton = field.closest(".ant-input-group")
      ?.querySelector(".ant-input-group-addon");
    if (!searchButton) return false;
    searchButton.click();
    return true;
  })()`);
  if (!submitted) throw new Error("Không tìm kiếm được sản phẩm trên trang hoa hồng");
  await session.pressEnter();

  let result = null;
  for (let attempt = 0; attempt < 40 && !result; attempt++) {
    await new Promise((resolve) => setTimeout(resolve, 250));
    const loggedOut = await evaluate(`location.pathname.includes("/buyer/login")`);
    if (loggedOut) throw new Error("Phiên Shopee đã đăng xuất; hãy đăng nhập lại Edge");
    result = await evaluate(`(() => {
      const anchor = [...document.querySelectorAll("a[href]")]
        .find((candidate) => candidate.href.includes("/offer/product_offer/${itemId}"));
      if (!anchor) return null;
      const text = anchor.innerText.trim();
      const rateMatch = text.match(/Tỷ lệ hoa hồng\\s+([0-9]+(?:[,.][0-9]+)?)%/i);
      if (!rateMatch) return null;
      return JSON.stringify({
        itemId: ${encodedItemId}, found: true,
        ratePercent: Number(rateMatch[1].replace(",", ".")), sourceText: text
      });
    })()`);
  }
  console.log(result || JSON.stringify({ itemId, found: false }));
} finally {
  await session.close();
}
