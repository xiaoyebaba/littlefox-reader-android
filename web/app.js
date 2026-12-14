const $ = selector => document.querySelector(selector);
const icons = {
  book:'M12 6Q7 3 2 5V19Q7 17 12 20Q17 17 22 19V5Q17 3 12 6V20',
  list:'M4 6h1m4 0h11M4 12h1m4 0h11M4 18h1m4 0h11',
  repeat:'M4 11V9a4 4 0 0 1 4-4h12l-3-3m3 3-3 3m3 5v2a4 4 0 0 1-4 4H4l3-3m-3 3 3 3',
  sound:'M3 9h4l5-5v16l-5-5H3zM16 8q4 4 0 8M19 5q7 7 0 14',
  play:'M6 3L20 12L6 21Z', stop:'M5 5H19V19H5Z'
};
function icon(key) {
  const fill = ['play','stop'].includes(key) ? 'currentColor' : 'none';
  return `<svg viewBox="0 0 24 24" fill="${fill}" stroke="currentColor" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"><path d="${icons[key]}"/></svg>`;
}
document.querySelectorAll('[data-icon]').forEach(el => el.innerHTML=icon(el.dataset.icon));
const bookTitle = $('#bookName').textContent;
let source=null, page=0, scan=null, rows=[], speed=1, playing=-1, repeat=false;
let generation=0, request=0, timer, audio, noticeTimer, currentUtterance;
function notice(text, delay=3500) {
  clearTimeout(noticeTimer);
  $('output').textContent=text;
  $('output').hidden=!text;
  if(delay) noticeTimer=setTimeout(()=> $('output').hidden=true,delay);
}
function highlight(index) {
  playing=index;
  for(const selector of ['.line','.wordRow','.spot']) {
    document.querySelectorAll(selector).forEach((el,i)=>el.classList.toggle('active',i===index));
  }
  $('#play').innerHTML=index<0 ? icon('play')+' 整页连读' : icon('stop')+' 停止播放';
}
function stop() {
  generation++;
  clearTimeout(timer);
  audio?.pause();
  audio=null;
  window.speechSynthesis?.cancel();
  window.Android?.stop();
  highlight(-1);
}
let finishSpeech;
window.speechDone=(id,ok)=>{if(id===generation) finishSpeech(ok)};
function speak(text,done) {
  const id=generation;
  finishSpeech=ok=>{
    if(id!==generation) return;
    if(ok) done();
    else { stop(); notice('请检查设备是否已安装英语语音包'); }
  };
  if(window.Android) return Android.read(text,speed,id);
  if(!window.speechSynthesis) return finishSpeech(false);
  const voice=new SpeechSynthesisUtterance(text);
  currentUtterance=voice;
  voice.lang='en-US';
  voice.rate=speed*.88;
  const finish=finishSpeech;
  voice.onend=()=>finish(true);
  voice.onerror=()=>finish(false);
  speechSynthesis.speak(voice);
}
function play(index,all=false) {
  stop();
  if(!rows[index]) return;
  highlight(index);
  const id=generation;
  const done=()=>{
    if(id!==generation) return;
    if(repeat || (all && index+1<rows.length)) {
      timer=setTimeout(()=>play(repeat?index:index+1,all),500);
    } else highlight(-1);
  };
  if(source) return speak(rows[index].text,done);
  audio=new Audio(`line${4*page+index}.wav`);
  audio.playbackRate=speed;
  audio.onended=done;
  audio.play().catch(()=>{if(id===generation) speak(rows[index].text,done)});
}
$('#play').onclick=()=> playing>=0 ? stop() : play(0,true);
$('#repeat').onclick=()=>{
  repeat=!repeat;
  $('#repeat').setAttribute('aria-pressed',repeat);
};
$('#rate').onclick=()=>{
  const rates=[.6,.8,1,1.2];
  speed=rates[(rates.indexOf(speed)+1)%rates.length];
  $('#rate').textContent=speed.toFixed(1)+'× 语速';
  if(audio) audio.playbackRate=speed;
};
$('#translate').onclick=()=>{
  const hidden=$('#lines').classList.toggle('hide-cn');
  $('#translate').setAttribute('aria-pressed',!hidden);
};
function button(label,click) {
  const el=document.createElement('button');
  el.textContent=label;
  el.onclick=click;
  return el;
}
function render() {
  stop();
  const count=source?.pdf?.numPages || (source?1:lessons.length);
  $('#prev').disabled=page===0;
  $('#next').disabled=page===count-1;
  $('#counter').textContent=`${page+1} / ${count}`;
  $('#bookName').textContent=source?.file.name || bookTitle;
  $('#unit').textContent=source?`第 ${page+1} 页`:`Unit ${page+1}`;
  $('#topic').textContent=source?'课文点读':lessons[page][0];
  $('article').classList.toggle('pdf',!!source);
  $('img').hidden=!!source;
  $('#translate').hidden=wordMode || !!source;
  $('canvas').hidden=$('#mode').hidden=$('#edit').hidden=!source;
  $('#lines').replaceChildren();
  $('#lines').scrollTop=0;
  $('#spots').replaceChildren();
  if(source) {
    const canvas=$('canvas');
    canvas.width=scan.canvas.width;
    canvas.height=scan.canvas.height;
    canvas.getContext('2d').drawImage(scan.canvas,0,0);
    const mode=$('#mode').value;
    rows=source.edits.get(page+mode) ?? bubbleGroups(scan,mode).map(row=>({...row}));
  } else rows=lessons[page][2].map(([text,cn])=>({text,cn}));
  drawRows();
}
function drawRows() {
  $('#lines').replaceChildren();
  $('#spots').replaceChildren();
  $('#play').disabled=!rows.length;
  if(!rows.length) $('#lines').textContent='未识别到英文，请翻页或换一张清晰的照片。';
  rows.forEach(({text,cn,x0,x1,y0,y1},i)=>{
    const line=button('',()=>play(i));
    line.className='line';
    if(!source) line.innerHTML='<i class="avatar"></i>';
    const label=document.createElement('span');
    label.textContent=text;
    if(cn) {
      const sub=document.createElement('small');
      sub.textContent=cn;
      label.append(sub);
    }
    line.append(label);
    line.insertAdjacentHTML('beforeend',icon('sound'));
    $('#lines').append(wordMode ? wordButtons(text) : line);
    if(source) {
      const spot=button('',()=>play(i));
      spot.className='spot';
      spot.setAttribute('aria-label',text);
      const {width,height}=scan.canvas;
      Object.assign(spot.style,{left:100*x0/width+'%',top:100*y0/height+'%',width:100*(x1-x0)/width+'%',height:100*(y1-y0)/height+'%'});
      $('#spots').append(spot);
    }
  });
}
async function openPage(number,file) {
  stop();
  const id=++request;
  let nextSource=file===null ? null : source;
  notice('');
  try {
    if(file || nextSource) notice('正在读取课本并识别英文…',0);
    if(file) {
      nextSource={file,edits:new Map()};
      if(/\.pdf$/i.test(file.name)||file.type==='application/pdf') {
        nextSource.pdf=await pdfjsLib.getDocument({data:await file.arrayBuffer(),isEvalSupported:false}).promise;
      }
    }
    const result=nextSource ? await readPage(nextSource,number) : null;
    if(id!==request) return;
    if(nextSource!==source) source?.pdf?.destroy();
    source=nextSource;
    scan=result;
    page=number;
    notice('');
    render();
  } catch(error) {
    console.error(error);
    if(id===request) notice('读取失败，请选择清晰的图片或未加密的 PDF');
  }
}
$('#mode').onchange=render;
$('#prev').onclick=()=>openPage(page-1);
$('#next').onclick=()=>openPage(page+1);
function popup(selector,title) {
  stop();
  const dialog=$(selector);
  if(title) dialog.querySelector('h2').textContent=title;
  dialog.showModal();
}
$('#contents').onclick=()=>{
  $('#units').replaceChildren();
  const total=source?.pdf?.numPages || (source?1:lessons.length);
  for(let i=0;i<total;i++) {
    const label=source?`第 ${i+1} 页`:`Unit ${i+1}　${lessons[i][0]}　${lessons[i][1]}`;
    const el=button(label,()=>{ $('#menu').close(); openPage(i) });
    if(i===page) el.className='current';
    $('#units').append(el);
  }
  popup('#menu','课本目录');
};
$('#edit').onclick=()=>{
  $('#units').replaceChildren();
  const fields=rows.map(row=>{
    const input=document.createElement('input');
    input.value=row.text;
    $('#units').append(input);
    return input;
  });
  $('#units').append(button('保存本页修改',()=>{
    rows=rows.map((row,i)=>({...row,text:fields[i].value.trim()})).filter(row=>row.text);
    source.edits.set(page+$('#mode').value,rows);
    drawRows();
    $('#menu').close();
  }));
  popup('#menu','校对英文 · 清空可删除');
};
for(const close of document.querySelectorAll('.close')) close.onclick=()=>close.parentNode.close();
$('#library').onclick=()=>popup('#shelf');
$('#sample').onclick=()=>{ $('#shelf').close(); openPage(0,null) };
const picker=$('input[type=file]');
$('#import').onclick=()=>picker.click();
picker.onchange=()=>{
  const file=picker.files[0];
  picker.value='';
  if(file) { $('#shelf').close(); openPage(0,file) }
};
for(const grade of ['三','四','五','六']) $('#grade').add(new Option(grade+'年级'));
function catalog() {
  $('#catalog').replaceChildren();
  for(const [grade,term,version,title,id] of books) {
    if(grade!==$('#grade').value || term!==$('#term').value) continue;
    const link=document.createElement('a');
    link.textContent=version.replace(/非常简单|简单|教材/g,'').trim()+' ↗';
    link.href='https://basic.smartedu.cn/tchMaterial/detail?contentType=assets_document&contentId='+id+'&catalogType=tchMaterial&subCatalog=tchMaterial';
    link.target='_blank';
    link.rel='noopener';
    const note=document.createElement('small');
    note.textContent=title;
    link.append(note);
    $('#catalog').append(link);
  }
}
$('#grade').onchange=$('#term').onchange=catalog;
let wordMode=false;
let vocabulary=new Set();
try { vocabulary=new Set(JSON.parse(localStorage.getItem('vocabulary') || '[]')); }
catch { notice('生词将在本次使用期间保存') }
function toggleWord(word) {
  if(vocabulary.has(word)) vocabulary.delete(word);
  else vocabulary.add(word);
  try { localStorage.setItem('vocabulary',JSON.stringify([...vocabulary])); }
  catch { notice('生词将在本次使用期间保存') }
}
function wordButtons(text) {
  const group=document.createElement('div');
  group.className='wordRow';
  for(const word of text.match(/[a-z]+(?:[’'-][a-z]+)*/ig) || []) {
    group.append(button(word,()=>{
      popup('#menu',word);
      const read=()=>{ stop(); speak(word,stop) };
      const save=button('',()=>{toggleWord(word); update()});
      const update=()=>save.textContent=vocabulary.has(word)?'取消收藏':'收藏到生词本';
      update();
      $('#units').replaceChildren(button('再读一遍',read),save);
      read();
    }));
  }
  return group;
}
$('#saved').onclick=()=>{
  function refresh() {
    $('#units').textContent=vocabulary.size?'':'点「单词」，选择想练习的词并收藏。';
    for(const word of vocabulary) {
      const row=document.createElement('div');
      row.className='saveRow';
      row.append(button(word,()=>{stop();speak(word,stop)}),button('移除',()=>{toggleWord(word);refresh()}));
      $('#units').append(row);
    }
  }
  refresh();
  popup('#menu','生词本');
};
$('#words').onclick=()=>{
  stop();
  wordMode=!wordMode;
  $('#words').setAttribute('aria-pressed',wordMode);
  $('#words').textContent=wordMode?'整句':'单词';
  $('#translate').hidden=wordMode || !!source;
  drawRows();
};
document.addEventListener('visibilitychange',()=>{if(document.hidden) stop()});
catalog();
render();

