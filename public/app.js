const form = document.querySelector('#search-form');
const input = document.querySelector('#search-input');
const products = document.querySelector('#products');
const loading = document.querySelector('#loading');
const errorBox = document.querySelector('#error');
const resultTitle = document.querySelector('#result-title');
const shopeeSearchLink = document.querySelector('#shopee-search-link');
const recentSearches = document.querySelector('#recent-searches');
const linkMakerForm = document.querySelector('#link-maker-form');
const productLinkInput = document.querySelector('#product-link-input');
const affiliateOutputWrap = document.querySelector('#affiliate-output-wrap');
const affiliateOutput = document.querySelector('#affiliate-output');
const openAffiliateLink = document.querySelector('#open-affiliate-link');
const linkMakerMessage = document.querySelector('#link-maker-message');
let currentProducts = [];
let currentQuery = '';
const AFFILIATE_CONFIG = Object.freeze({ affiliateId: '17331370024', subId: 'timgiare-link-web-compare-v1' });

const money = new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' });
const number = new Intl.NumberFormat('vi-VN');

function escapeHtml(value) {
  return String(value).replace(/[&<>'"]/g, character => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;'
  })[character]);
}

function getAffiliateConfig() {
  return AFFILIATE_CONFIG;
}

function affiliateLink(destination) {
  const config = getAffiliateConfig();
  if (!config?.affiliateId) return destination;
  const link = new URL('https://s.shopee.vn/an_redir');
  link.searchParams.set('origin_link', destination);
  link.searchParams.set('affiliate_id', config.affiliateId);
  if (config.subId) link.searchParams.set('sub_id', config.subId);
  return link.toString();
}

function validShopeeUrl(value) {
  try {
    const url = new URL(value);
    const host = url.hostname.toLowerCase();
    return url.protocol === 'https:' && (host === 'shopee.vn' || host.endsWith('.shopee.vn')
      || host === 'shope.ee' || host === 'vn.shp.ee');
  } catch {
    return false;
  }
}

function productCard(item) {
  const configured = Boolean(getAffiliateConfig()?.affiliateId);
  const url = item.affiliateUrl || affiliateLink(item.productUrl);
  return `
    <article class="product">
      <img class="product-image" src="${escapeHtml(item.image)}" alt="" loading="lazy">
      <div class="product-body">
        <div class="badges">
          ${item.cheapest ? '<span class="badge">RẺ NHẤT</span>' : ''}
          ${item.mall ? '<span class="badge mall">SHOPEE MALL</span>' : ''}
        </div>
        <h3>${escapeHtml(item.name)}</h3>
        <p class="shop">${escapeHtml(item.shop)}</p>
        <div class="price-row">
          <div class="total"><small>Tổng dự kiến</small><strong>${money.format(item.totalPrice)}</strong></div>
          <div class="rating">★ ${item.rating}<br>${number.format(item.sold)} đã bán</div>
        </div>
        <div class="breakdown">
          <span><i>Giá sản phẩm</i><b>${money.format(item.price)}</b></span>
          <span><i>Phí vận chuyển</i><b>+ ${money.format(item.shippingFee)}</b></span>
          <span><i>Ưu đãi dự kiến</i><b>− ${money.format(item.discount)}</b></span>
        </div>
        <a class="buy" href="${escapeHtml(url)}" target="_blank" rel="noopener noreferrer">${configured ? 'Mua qua link Affiliate' : 'Xem trên Shopee'} →</a>
      </div>
    </article>`;
}

function refreshAffiliateState() {
  const config = getAffiliateConfig();
  if (currentQuery) {
    const destination = `https://shopee.vn/search?keyword=${encodeURIComponent(currentQuery)}`;
    shopeeSearchLink.href = affiliateLink(destination);
  }
  if (currentProducts.length) products.innerHTML = currentProducts.map(productCard).join('');
}

function getRecentSearches() {
  try {
    return JSON.parse(localStorage.getItem('timgiare.recentSearches') || '[]');
  } catch {
    return [];
  }
}

function renderRecentSearches() {
  const searches = getRecentSearches();
  recentSearches.classList.toggle('hidden', searches.length === 0);
  recentSearches.innerHTML = searches.length ? '<span>Tìm gần đây:</span>' + searches
    .map(query => `<button type="button" data-query="${escapeHtml(query)}">${escapeHtml(query)}</button>`)
    .join('') : '';
}

function rememberSearch(query) {
  const searches = [query, ...getRecentSearches().filter(item => item !== query)].slice(0, 5);
  localStorage.setItem('timgiare.recentSearches', JSON.stringify(searches));
  renderRecentSearches();
}

async function search(query) {
  loading.classList.remove('hidden');
  errorBox.classList.add('hidden');
  products.innerHTML = '';
  try {
    const response = await fetch(`/api/search?q=${encodeURIComponent(query)}`);
    const payload = await response.json();
    if (!response.ok) throw new Error(payload.message || 'Không thể tìm sản phẩm');
    resultTitle.textContent = `Kết quả cho “${payload.query}”`;
    currentQuery = payload.query;
    currentProducts = payload.products;
    shopeeSearchLink.href = affiliateLink(`https://shopee.vn/search?keyword=${encodeURIComponent(payload.query)}`);
    products.innerHTML = currentProducts.map(productCard).join('');
    rememberSearch(payload.query);
    if (!payload.products.length) products.innerHTML = '<p>Chưa tìm thấy sản phẩm phù hợp.</p>';
    document.querySelector('#results-section').scrollIntoView({ behavior: 'smooth', block: 'start' });
  } catch (error) {
    errorBox.textContent = error.message;
    errorBox.classList.remove('hidden');
  } finally {
    loading.classList.add('hidden');
  }
}

form.addEventListener('submit', event => {
  event.preventDefault();
  const query = input.value.trim();
  if (query.length >= 2) search(query);
});

recentSearches.addEventListener('click', event => {
  const button = event.target.closest('button[data-query]');
  if (!button) return;
  input.value = button.dataset.query;
  search(button.dataset.query);
});

linkMakerForm.addEventListener('submit', async event => {
  event.preventDefault();
  const productUrl = productLinkInput.value.trim();
  affiliateOutputWrap.classList.add('hidden');
  linkMakerMessage.textContent = 'Đang tạo link hoa hồng…';
  try {
    const response = await fetch('/api/affiliate-link', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ url: productUrl })
    });
    const payload = await response.json();
    if (!response.ok) throw new Error(payload.message || 'Không thể tạo link Affiliate.');
    const shareUrl = payload.shortUrl || payload.affiliateUrl;
    affiliateOutput.value = shareUrl;
    openAffiliateLink.href = shareUrl;
    affiliateOutputWrap.classList.remove('hidden');
    linkMakerMessage.textContent = payload.shortUrl
      ? `Đã tạo link rút gọn chính thức từ Shopee Open API · Sub ID ${payload.subId}.`
      : payload.alreadyAffiliate
        ? `Link này đã có Affiliate ID ${payload.affiliateId}. Chưa tạo được mã ngắn nên giữ nguyên link hợp lệ.`
        : `Đã gắn Affiliate ID ${payload.affiliateId} · Sub ID ${payload.subId}. Đây là link đầy đủ; link ngắn sẽ tự xuất hiện sau khi Open API được cấp quyền.`;
  } catch (error) {
    linkMakerMessage.textContent = error.message;
  }
});

document.querySelector('#copy-affiliate-link').addEventListener('click', async () => {
  try {
    await navigator.clipboard.writeText(affiliateOutput.value);
  } catch {
    affiliateOutput.select();
    document.execCommand('copy');
  }
  linkMakerMessage.textContent = 'Đã sao chép link Affiliate. Bạn có thể gửi link này cho người mua.';
});

renderRecentSearches();
refreshAffiliateState();
search(input.value);
