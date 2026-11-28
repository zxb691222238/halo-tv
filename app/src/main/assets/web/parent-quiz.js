/* Loaded on the family page only. Answers are fetched with the parent's PIN and kept in memory. */
'use strict';
window.haloParentQuestions = function ({root, el, H, t, lang, api, toast, authorize, hasPin, pinSet}) {
 const words = {
  intro:['先在儿童模式设好答题间隔。每轮 5 题，优先使用所选题库。不足 5 题会按电视设置的年级和科目补齐。新设置从下一轮生效。','Set a quiz interval in Kids mode. Each round has five questions. The selected bank comes first. Any gaps use the TV’s grade and subject. Changes start next round.','Задайте интервал в детском режиме. В раунде пять вопросов. Недостающие добавляются по классу и предмету из настроек ТВ. Изменения действуют со следующего раунда.','Встановіть інтервал у дитячому режимі. У раунді п’ять запитань. Решту додаємо за класом і предметом у налаштуваннях ТБ. Зміни діють з наступного раунду.','Балалар режимінде сұрақ аралығын орнатыңыз. Әр айналымда бес сұрақ. Жетпегені теледидардағы сынып пен пәнге сай қосылады. Өзгеріс келесі айналымнан басталады.'],
  banks:['我的题库','Question banks','Мои наборы','Мої набори','Сұрақ жинақтары'],
  count:['共 {n} / 80 题，最多 6 套题库','{n} / 80 questions · Up to 6 banks','{n} / 80 вопросов · До 6 наборов','{n} / 80 запитань · До 6 наборів','{n} / 80 сұрақ · 6 жинаққа дейін'],
  addBank:['新建题库','New bank','Новый набор','Новий набір','Жаңа жинақ'],
  bankName:['题库名称','Bank name','Название набора','Назва набору','Жинақ атауы'],
  choose:['答题时使用这套题','Use this bank for quizzes','Использовать этот набор','Використовувати цей набір','Осы жинақты қолдану'],
  active:['使用中','In use','Выбран','Обрано','Қолданылуда'],
  noBank:['可以为每个孩子建一套题库，也可以导入家人分享的题库。','Create a bank for each child or import one shared by your family.','Создайте отдельный набор для каждого ребёнка или импортируйте готовый.','Створіть окремий набір для кожної дитини або імпортуйте готовий.','Әр балаға жеке жинақ жасаңыз немесе дайын жинақты импорттаңыз.'],
  empty:['先添加一道题，再开启使用。','Add a question to enable this bank.','Добавьте вопрос, чтобы включить набор.','Додайте запитання, щоб увімкнути набір.','Қосу үшін алдымен сұрақ жазыңыз.'],
  newQ:['添加题目','Add question','Добавить вопрос','Додати запитання','Сұрақ қосу'],
  edit:['编辑题目','Edit question','Изменить вопрос','Змінити запитання','Сұрақты өңдеу'],
  prompt:['题目','Question','Вопрос','Запитання','Сұрақ'],
  choices:['填写 2–4 个选项，并点选正确答案','Enter 2–4 options and select the correct answer','Введите 2–4 варианта и отметьте правильный','Введіть 2–4 варіанти та позначте правильний','2–4 нұсқа енгізіп, дұрыс жауапты таңдаңыз'],
  option:['选项','Option','Вариант','Варіант','Нұсқа'],
  correct:['正确答案','Correct answer','Верный ответ','Правильна відповідь','Дұрыс жауап'],
  save:['保存','Save','Сохранить','Зберегти','Сақтау'],
  rename:['重命名','Rename','Переименовать','Перейменувати','Атауын өзгерту'],
  remove:['删除','Delete','Удалить','Видалити','Жою'],
  removeAsk:['确定删除「{name}」？','Delete “{name}”?','Удалить «{name}»?','Видалити «{name}»?','«{name}» жойылсын ба?'],
  import:['导入题库','Import bank','Импорт набора','Імпорт набору','Жинақты импорттау'],
  export:['导出题库','Export bank','Экспорт набора','Експорт набору','Жинақты экспорттау'],
  importAsk:['导入「{name}」的 {n} 道题？将新增一套题库。','Import {n} questions from “{name}” as a new bank?','Импортировать «{name}» в новый набор ({n} вопросов)?','Імпортувати «{name}» у новий набір ({n} запитань)?','«{name}» жаңа жинақ ретінде импортталсын ба ({n} сұрақ)?'],
  invalid:['请检查题目、选项和正确答案，名称与题目不能重复，也不能超出上限。','Check the question, choices and answer. Names and questions must be unique and within the limits.','Проверьте вопрос, варианты и ответ. Имена и вопросы должны быть уникальны и не превышать лимиты.','Перевірте запитання, варіанти та відповідь. Назви й запитання мають бути унікальними та в межах обмежень.','Сұрақты, нұсқаларды және жауапты тексеріңіз. Атаулар мен сұрақтар қайталанбауы және шектен аспауы керек.'],
  conflict:['另一台手机已修改题库。请重新载入，再编辑。','Another phone changed the banks. Reload before editing.','Другой телефон изменил наборы. Обновите страницу.','Інший телефон змінив набори. Оновіть сторінку.','Басқа телефон жинақты өзгертті. Қайта жүктеңіз.'],
  reload:['重新载入','Reload','Обновить','Оновити','Қайта жүктеу'],
  failed:['未能保存或读取电视题库，请检查连接后重试。','Could not access the TV bank. Check the connection and retry.','Не удалось открыть или сохранить набор. Проверьте соединение.','Не вдалося відкрити чи зберегти набір. Перевірте з’єднання.','Жинаққа қол жеткізу мүмкін болмады. Байланысты тексеріңіз.']
 };
 const pos = ['zh','en','ru','uk','kk'].indexOf(lang);
 const w = key => words[key][pos] || words[key][1];
 const msg = (key, params) => w(key).replace(/\{(\w+)\}/g, (_, k) => params[k]);
 const button = (label, action, primary = false) => {
  const node = el('button', 'halo-action' + (primary ? '' : ' secondary'), label);
  node.type = 'button'; node.onclick = action; return node;
 };
 const actions = (...items) => { const row = el('div','halo-actions'); row.append(...items); return row; };
 const note = value => el('p','halo-note',value);
 const panel = title => { const pane = el('div','halo-card pq-card'); if (title) pane.append(el('h2','',title)); return pane; };
 const selectBox = () => el('select','pq-select');
 const count = model => model.banks.reduce((sum, bank) => sum + bank.questions.length, 0);
 const localCopy = () => JSON.parse(JSON.stringify(model));
 const cleanText = (value, limit) => typeof value === 'string' && value.trim().length > 0 &&
     value.trim().length <= limit && !/[\x00-\x1f\x7f]/.test(value.trim());
 let model = null, view = 0, epoch = 0, busy = false, stale = false;
 const css = document.createElement('style');
 css.textContent = '.pq-card{padding-bottom:14px}.pq-card .pq-select,.pq-card .pq-input{width:100%;min-height:44px;margin:5px 0 10px;border:1px solid #ccd7e4;border-radius:10px;background:#fff;color:#17243c;padding:8px;font:inherit;box-sizing:border-box}.pq-card .pq-option{display:flex;align-items:center;gap:10px}.pq-option input[type=radio],.pq-switch input{width:22px;height:22px;flex-shrink:0}.pq-card .pq-switch{display:flex;align-items:center;gap:10px;padding:12px 0;font-weight:600}.pq-card .pq-item{display:block;text-align:start;width:100%;min-height:44px;padding:10px 0;border:0;border-bottom:1px solid #e5eaf0;background:none;color:#243854;font:inherit;overflow-wrap:anywhere}.pq-card label{color:#243854}.pq-card .halo-actions{flex-wrap:wrap}';
 document.head.append(css);
 function close() { epoch++; model = null; view = 0; busy = false; stale = false; root.inert = false; root.removeAttribute('aria-busy'); root.replaceChildren(); }
 function gate() {
  const box = panel(H('parentQuiz'));
  box.append(note(pinSet() ? H('parentQuizHint') : H('needPin')));
  box.append(actions(button(H('authorize'), async () => {
   const visit = epoch;
   if (await authorize() && visit === epoch) load();
  }, true)));
  root.replaceChildren(box);
 }
 async function load() {
  const visit = ++epoch;
  model = null; busy = false; stale = false;
  if (!hasPin()) { gate(); return; }
  root.replaceChildren(note(H('loading')));
  try {
   const data = await api('api/kids/questions', {action:'read'});
   if (visit !== epoch) return;
   if (data.kidsLocked) { gate(); return; }
   if (!Array.isArray(data.banks)) throw new Error('read');
   model = data; view = data.selected; draw();
  } catch (error) {
   if (visit === epoch) root.replaceChildren(note(w('failed')), actions(button(w('reload'), load)));
  }
 }
 async function save(next, index) {
  if (busy || stale || !model) return;
  const visit = epoch; busy = true;
  root.setAttribute('aria-busy','true');
  root.inert = true;
  try {
   const data = await api('api/kids/questions', {action:'save', revision:model.revision,
      enabled:next.enabled?'1':'0', selected:next.selected, banks:JSON.stringify(next.banks)});
   if (visit !== epoch) return;
   if (data.kidsLocked) { model = null; gate(); return; }
   if (data.error === 'conflict') {
    stale = true; root.replaceChildren(note(w('conflict')),actions(button(w('reload'),load,true))); return;
   }
   if (data.error || !Number.isSafeInteger(data.revision)) { toast(w(data.error==='invalid'?'invalid':'failed'),true); return; }
   next.revision = data.revision; model = next; view = index; draw();
  } catch (error) { if (visit === epoch) toast(w('failed'),true); }
  finally { if (visit === epoch) { busy = false; root.removeAttribute('aria-busy'); root.inert = false; } }
 }
 function validBank(bank) {
  if (!bank || !cleanText(bank.name,20) || !Array.isArray(bank.questions) || bank.questions.length > 80) return false;
  const prompts = new Set();
  return bank.questions.every(q => {
   if (!q || !cleanText(q.prompt,56) || prompts.has(q.prompt.trim()) || !Array.isArray(q.options) ||
       q.options.length < 2 || q.options.length > 4 || !q.options.every(s=>cleanText(s,18)) ||
       new Set(q.options.map(s=>s.trim())).size !== q.options.length || !Number.isInteger(q.answer) || q.answer < 0 || q.answer >= q.options.length) return false;
   prompts.add(q.prompt.trim()); return true;
  });
 }
 function alterBank(rename) {
  const prior = rename ? model.banks[view].name : '';
  const value = window.prompt(w('bankName'),prior);
  if (value === null) return;
  const name = value.trim();
  if (!cleanText(name,20) || model.banks.some((b,i) => b.name===name && (!rename || i!==view))) { toast(w('invalid'),true); return; }
  const next = localCopy();
  if (rename) next.banks[view].name = name;
  else next.banks.push({name,questions:[]});
  save(next,rename ? view : next.banks.length-1);
 }
 function exportBank() {
  const bank = model.banks[view];
  const url = URL.createObjectURL(new Blob([JSON.stringify({format:'halotv-parent-quiz-v1',bank},null,2)],{type:'application/json'}));
  const a = el('a'); a.href = url; a.download = 'HaloTV-' + bank.name.replace(/[^a-zA-Z0-9\u00a0-\uffff_-]/g,'_') + '.json';
  document.body.append(a); a.click(); a.remove(); setTimeout(()=>URL.revokeObjectURL(url),60000);
 }
 async function importBank(file) {
  if (!file) return;
  const visit = epoch;
  try {
   if (file.size > 262144) throw new Error('size');
   const raw = await new Promise((ok,fail)=>{const reader=new FileReader();reader.onload=()=>ok(reader.result);reader.onerror=fail;reader.readAsText(file);});
   if (visit !== epoch || !model) return;
   const data = JSON.parse(raw);
   if (data.format!=='halotv-parent-quiz-v1' || !validBank(data.bank) || count(model)+data.bank.questions.length>80 || model.banks.length>=6) throw new Error('format');
   const bank = {name:data.bank.name.trim(),questions:data.bank.questions.map(q=>({prompt:q.prompt.trim(),options:q.options.map(s=>s.trim()),answer:q.answer}))};
   if (model.banks.some(b=>b.name===bank.name)) {
    const name=window.prompt(w('bankName'),bank.name); if(name===null)return; bank.name=name.trim();
    if (!cleanText(bank.name,20) || model.banks.some(b=>b.name===bank.name)) throw new Error('name');
   }
   if (!window.confirm(msg('importAsk',{name:bank.name,n:bank.questions.length}))) return;
   const next = localCopy(); next.banks.push(bank); await save(next,next.banks.length-1);
  } catch (error) { if (visit===epoch) toast(w('invalid'),true); }
 }
 function edit(index) {
  const b = model.banks[view], q = b.questions[index];
  const box = panel(w(q?'edit':'newQ')), form = el('form');
  const label = el('label','',w('prompt')), prompt = el('input','pq-input');
  prompt.maxLength=56; prompt.required=true; prompt.value=q?q.prompt:''; label.append(prompt);
  form.append(label, note(w('choices')));
  const options = [], radios = [];
  for (let i=0;i<4;i++) {
   const row = el('div','pq-option'), radio = el('input'), input = el('input','pq-input');
   radio.type='radio'; radio.name='answer'; radio.checked=q ? q.answer===i : i===0;
   radio.setAttribute('aria-label',w('correct')+' '+(i+1)); input.maxLength=18;
   input.placeholder=w('option')+' '+(i+1); input.setAttribute('aria-label',input.placeholder); input.value=q?.options[i]||'';
   row.append(radio,input); form.append(row); options.push(input); radios.push(radio);
  }
  const submit = button(w('save'),null,true); submit.type='submit'; form.append(actions(submit,button(t('cancel'),draw)));
  form.onsubmit=e=>{
   e.preventDefault();
   const entries = options.map((input,i)=>({text:input.value.trim(),correct:radios[i].checked})).filter(o=>o.text);
   const entry={prompt:prompt.value.trim(),options:entries.map(o=>o.text),answer:entries.findIndex(o=>o.correct)};
   const next=localCopy(), bank=next.banks[view];
   if (q) bank.questions[index]=entry; else bank.questions.push(entry);
   if(!validBank(bank) || count(next)>80){toast(w('invalid'),true);return;}
   save(next,view);
  };
  if(q) form.append(actions(button(w('remove'),()=>{
   if(!window.confirm(msg('removeAsk',{name:q.prompt})))return;
   const next=localCopy();next.banks[view].questions.splice(index,1);
   if(next.selected===view && !next.banks[view].questions.length)next.enabled=false;
   save(next,view);
  })));
  box.append(form); root.replaceChildren(box); prompt.focus();
 }
 function draw() {
  const box=panel(w('banks'));
  box.append(note(w('intro')),note(msg('count',{n:count(model)})));
  const add=button(w('addBank'),()=>alterBank(false)), file=el('input');
  file.type='file'; file.accept='.json,application/json'; file.hidden=true;
  file.onchange=()=>{const selected=file.files[0];file.value='';importBank(selected);};
  const imp=button(w('import'),()=>file.click()); add.disabled=imp.disabled=model.banks.length>=6;
  if (!model.banks.length) {box.append(note(w('noBank')),actions(add,imp),file);root.replaceChildren(box);return;}
  const pick=selectBox(); pick.setAttribute('aria-label',w('banks'));
  for (const [i,b] of model.banks.entries()) {
   const opt=el('option','',b.name+(model.enabled && model.selected===i?' · '+w('active'):''));opt.value=String(i);pick.append(opt);
  }
  pick.value=String(view);pick.onchange=()=>{view=Number(pick.value);draw();};
  box.append(pick,actions(add,imp),file);
  const bank=model.banks[view], contents=panel(bank.name);
  const label=el('label','pq-switch'), toggle=el('input'); toggle.type='checkbox'; toggle.checked=model.enabled && model.selected===view;
  toggle.disabled=!bank.questions.length; toggle.onchange=async()=>{
   const next=localCopy(); next.enabled=toggle.checked; next.selected=view;
   await save(next,view);
   if (toggle.isConnected && model) toggle.checked=model.enabled && model.selected===view;
  };
  label.append(toggle,el('span','',w('choose')));contents.append(label);
  if(!bank.questions.length)contents.append(note(w('empty')));
  for(const [i,q] of bank.questions.entries()){
   const row=button((i+1)+'. '+q.prompt,()=>edit(i));row.className='pq-item';contents.append(row);
  }
  const plus=button(w('newQ'),()=>edit(-1),true);plus.disabled=count(model)>=80;
  const remove=button(w('remove'),()=>{
   if(!window.confirm(msg('removeAsk',{name:bank.name})))return;
   const next=localCopy();next.banks.splice(view,1);
   if(next.selected===view){next.enabled=false;next.selected=0;}
   else if(next.selected>view)next.selected--;
   save(next,Math.min(view,Math.max(0,next.banks.length-1)));
  });
  contents.append(actions(plus,button(w('rename'),()=>alterBank(true)),button(w('export'),exportBank),remove));
  root.replaceChildren(box,contents);
 }
 return {open:load,close};
};
