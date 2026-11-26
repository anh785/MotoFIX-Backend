const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {test} = require('node:test');
const assert = require('node:assert/strict');

// Three unmodified, pure declarations from MotoFix_UI_Demo_V6/assets/app.js.
// Point TH5_UI_V6_JS at the complete V6 file to exercise a local copy.
const source = fs.readFileSync(process.env.TH5_UI_V6_JS ||
    path.join(__dirname, 'ui-v6-snapshot.js'), 'utf8');
const declarations = ['const safe=', 'const money=', 'function quoteItems('].map(prefix => {
    const line = source.split(/\r?\n/).find(line => line.startsWith(prefix));
    assert.ok(line, 'Không tìm thấy ' + prefix + ' trong mã UI V6');
    return line;
});
const quoteItems = vm.runInNewContext([...declarations, 'quoteItems'].join('\n'));

test('TC-09 | Bảng giá hiển thị số lượng và thành tiền của dòng linh kiện', () => {
    const html = quoteItems({items: [{type: 'PART', name: 'Ruột xe', qty: 2, price: 35000}]});
    assert.match(html, /Ruột xe/);
    assert.match(html, /Linh kiện · SL 2/);
    assert.match(html, />70\.000đ</);
});
