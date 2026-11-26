const safe=x=>String(x??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const money=n=>new Intl.NumberFormat('vi-VN').format(Number(n)||0)+'đ';
function quoteItems(q){return `<table class="quote-table">${(q.items||[]).map(it=>`<tr><td>${safe(it.name)}<br><span class="soft-text">${it.type==='LABOR'?'Công sửa':'Linh kiện'} · SL ${Number(it.qty)||1}</span></td><td class="right">${money((it.qty||1)*it.price)}</td></tr>`).join('')}</table>`}
