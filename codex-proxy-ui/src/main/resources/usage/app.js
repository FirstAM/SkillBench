'use strict';
const $ = selector => document.querySelector(selector);
const demo = location.pathname === '/usage/demo';
const palette = ['#5947dc','#20a38e','#f2a049','#7788ab'];
const harnesses = ['Claude Code','OpenCode','Pi','Без харнесса'];
const groups = {harness:'Харнесс',model:'Модель',session:'Сессия'};
const number = n => n.toLocaleString('ru-RU',{maximumFractionDigits:1});
const pct = n => n > 0 && n < 0.1 ? '<0,1%' : number(n) + '%';
const date = (seconds, options) => new Date(seconds*1000).toLocaleString('ru-RU',options);
const day = {day:'numeric', month:'long'};
const time = {hour:'2-digit',minute:'2-digit'};
const count = n => number(n) + ' ' + ({one:'запрос',few:'запроса',many:'запросов'})[new Intl.PluralRules('ru').select(n)];
const sum = (rows, get) => rows.reduce((total,row) => total + get(row),0);
const tokenCount = rows => sum(rows,row => row.tokens.totalTokens);
const estimate = rows => sum(rows,row => row.estimatedPercent || 0);
const color = name => palette[harnesses.indexOf(name)] || palette[3];
let summary, grouping = 'harness';

function el(tag, text, cls) {
  const node = document.createElement(tag);
  if (text !== undefined) node.textContent = text;
  if (cls) node.className = cls;
  return node;
}

function renderQuota({rows,limit}) {
  const used = limit?.usedPercent;
  const estimated = estimate(rows);
  $('#percent').textContent = limit ? pct(used) : '—';
  $('#caption').textContent = limit ? 'израсходовано' : 'лимит недоступен';
  $('#estimated').textContent = estimated ? '≈ ' + pct(estimated) : '—';
  $('#unknown').textContent = limit ? pct(Math.max(0,used-estimated)) : '—';
  $('#reset').textContent = limit ? 'Сброс лимита ' + date(limit.resetsAt,{...day,...time}) : 'Codex не передал недельный лимит';
  const dial = $('#dial');
  dial.replaceChildren();
  for(let i=0;i<100;i++){
    const tick = document.createElementNS(dial.namespaceURI,'path');
    tick.setAttribute('d','M150 14 v25');
    tick.setAttribute('stroke', i<estimated ? 'var(--indigo)' : i<used ? 'var(--other)' : '#e8ebf3');
    tick.setAttribute('stroke-width','3.1');
    tick.setAttribute('stroke-linecap','round');
    tick.setAttribute('transform','rotate(' + (-112+224*i/99) + ' 150 148)');
    dial.append(tick);
  }
}

function renderChart({rows,since}) {
  $('#tokens').textContent = number(tokenCount(rows));
  $('#requests').textContent = count(sum(rows,r => r.requests));
  const names = harnesses.filter(name => rows.some(r => r.harness===name));
  const series = Array.from({length:7},(_,i) => rows.filter(r => r.day===i));
  const max = Math.max(4,...series.map(tokenCount));
  const unit = 10 ** Math.floor(Math.log10(max/4));
  const step = Math.ceil(max/4/unit)*unit;
  const chart = $('#chart');
  chart.replaceChildren();
  for(let i=0;i<=4;i++){
    const line = el('div',undefined,'gridline');
    line.style.bottom = 25*i + '%';
    const n = step*i;
    line.append(el('span',n>=1e6 ? number(n/1e6)+' млн' : n>=1000 ? number(n/1000)+' тыс.' : number(n)));
    chart.append(line);
  }
  const bars = el('div',undefined,'bars');
  series.forEach((items,i) => {
    const total = tokenCount(items);
    const start = since+86400*i;
    const bar = el('div',undefined,'day');
    const stack = el('div',undefined,'stack');
    stack.style.height = 100*total/(4*step)+'%';
    const lines = [date(start,{...day,...time}) + ' – ' + date(start+86400,{...day,...time}),number(total)+' токенов'];
    for (const name of names) {
      const n = tokenCount(items.filter(r => r.harness===name));
      if (!n) continue;
      const segment = el('i');
      segment.style.background = color(name);
      segment.style.height = 100*n/total+'%';
      stack.append(segment);
      lines.push(name + '   ' + number(n));
    }
    const label = date(start,{day:'numeric',month:'short'}).replace('.','');
    bar.setAttribute('aria-label',lines.join(', '));
    bar.tabIndex = 0;
    const tick = el('time',label.split(' ')[0]);
    tick.append(el('span',label.substring(tick.textContent.length)));
    bar.append(stack,tick,el('span',lines.join('\n'),'tip'));
    bars.append(bar);
  });
  chart.append(bars);
  const legend = $('#legend');
  legend.replaceChildren();
  for (const name of names) {
    const dot = el('i',undefined,'dot');
    dot.style.background = color(name);
    const tag = el('span',name);
    tag.prepend(dot);
    legend.append(tag);
  }
  if (!names.length) legend.textContent = 'Нет данных за этот период';
}

function renderTable() {
  const rows = summary.rows;
  const all = tokenCount(rows);
  const byKey = new Map();
  for (const row of rows) {
    const key = row[grouping] || 'Без ID';
    if (!byKey.has(key)) byKey.set(key,[]);
    byKey.get(key).push(row);
  }
  $('#group').textContent = groups[grouping];
  const body = $('#rows');
  body.replaceChildren();
  const ordered = [...byKey].sort((a,b) => tokenCount(b[1])-tokenCount(a[1]));
  for (const [name,items] of ordered) {
    const total = tokenCount(items);
    const rate = estimate(items);
    const tr = el('tr');
    const label = el('td');
    const title = el('div',undefined,'name');
    const icon = el('i',grouping==='session' ? '#' : grouping==='model' ? '◇' : name.charAt(0));
    icon.style.color = grouping==='model' ? '#546283' : color(items[0].harness);
    const text = el('span',name);
    text.title = name;
    title.append(icon,text);
    label.append(title);
    tr.append(label,el('td',number(sum(items,r => r.requests))));
    for (const key of ['inputTokens','cachedInputTokens','outputTokens']){
      tr.append(el('td',number(sum(items,r => r.tokens[key]))));
    }
    const tokens = el('td',number(total));
    tokens.append(el('small',all ? pct(100*total/all) : '—'));
    tokens.title = 'Доля всех токенов прокси';
    tr.append(tokens,el('td',rate ? '≈ '+pct(rate) : '—'));
    body.append(tr);
  }
  $('#empty').hidden = rows.length > 0;
  $('#coverage').hidden = !rows.length;
  const measured = sum(rows,r => r.measured);
  const requests = sum(rows,r => r.requests);
  $('#coverage').textContent = 'Запросы с замером лимита до и после выполнения · ' + number(measured) + ' из ' + number(requests) + '. Прочерк означает, что измеримого изменения нет.';
}

function render(data) {
  summary = data;
  for (const row of data.rows) row.harness ||= 'Без харнесса';
  const end = data.limit?.resetsAt ?? data.updatedAt;
  $('#period').textContent = (data.limit ? 'Неделя Codex' : 'Последние 7 дней') + ' · ' + date(data.since,day) + ' – ' + date(end,day);
  $('#updated').textContent = 'Обновлено в ' + date(data.updatedAt,time);
  renderQuota(data);
  renderChart(data);
  renderTable();
}

async function load() {
  $('#refresh').disabled = true;
  try {
    const response = await fetch(demo ? '/usage/demo.json' : '/usage/data',{cache:'no-store'});
    if (!response.ok) throw Error();
    render(await response.json());
    $('#error').hidden = true;
  } catch {
    $('#error').hidden = false;
    if (!summary) $('#period').textContent = 'Данные недоступны';
  } finally {
    $('#refresh').disabled = false;
  }
}

for (const tab of document.querySelectorAll('[data-key]')) {
  tab.onclick = () => {
    $('.tabs [aria-pressed=true]').setAttribute('aria-pressed','false');
    tab.setAttribute('aria-pressed','true');
    grouping = tab.dataset.key;
    if (summary) renderTable();
  };
}
$('#refresh').setAttribute('aria-label','Обновить статистику');
$('#refresh').onclick = load;
if (demo) {
  $('.demo').hidden = false;
  $('#switch').href = '/usage';
  $('#switch').textContent = 'Мои данные';
  $('.update').hidden = true;
}
load();
