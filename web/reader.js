let engine;
async function recognize(canvas, cleanBackground = true) {
  if (!engine) {
    const url = URL.createObjectURL(new Blob([engineSource], {type:'text/javascript'}));
    const data = Uint8Array.from(atob(englishData), c => c.charCodeAt(0));
    engine = Tesseract.createWorker([{code:'eng', data}], 1, {
      workerPath:url, workerBlobURL:false, cacheMethod:'none', errorHandler:console.error
    }).catch(error => {engine = null; throw error}).finally(() => URL.revokeObjectURL(url));
  }
  const worker = await engine;
  await worker.setParameters({tessedit_pageseg_mode:'11'});
  const clean = document.createElement('canvas');
  clean.width=canvas.width;
  clean.height=canvas.height;
  const ctx=clean.getContext('2d');
  if (cleanBackground) {
    const pixels=canvas.getContext('2d').getImageData(0,0,canvas.width,canvas.height);
    for(let i=0;i<pixels.data.length;i+=4) {
      const [r,g,b]=[pixels.data[i],pixels.data[i+1],pixels.data[i+2]];
      if(r+g+b>400) pixels.data.fill(255,i,i+3);
    }
    ctx.putImageData(pixels,0,0);
  }
  const {data} = await worker.recognize(cleanBackground ? clean : canvas);
  return data.lines.filter(line => line.confidence > 32).flatMap(line => {
    const cleanText = text => text.trim().replace(/(^|\s)\|(?=\s|[’']|$)/g, '$1I');
    if (cleanBackground || !line.words?.length) return [{...line.bbox, text: cleanText(line.text)}];
    // Sparse recognition can group words across the borders of adjacent table cells.
    const groups = [[]];
    for (const word of line.words) {
      const group = groups.at(-1);
      const previous = group.at(-1);
      const height = Math.max(1, word.bbox.y1 - word.bbox.y0);
      if (previous && word.bbox.x0 - previous.bbox.x1 > 1.25 * height) groups.push([]);
      groups.at(-1).push(word);
    }
    if (groups.length === 1) return [{...line.bbox, text: cleanText(line.text)}];
    return groups.map(words => ({
      x0: Math.min(...words.map(word => word.bbox.x0)),
      y0: Math.min(...words.map(word => word.bbox.y0)),
      x1: Math.max(...words.map(word => word.bbox.x1)),
      y1: Math.max(...words.map(word => word.bbox.y1)),
      text: cleanText(words.map(word => word.text).join(' '))
    }));
  });
}

async function readPage(source, number) {
  const canvas = document.createElement('canvas');
  const ctx = canvas.getContext('2d', {willReadFrequently:true});
  let lines = [];
  if (source.pdf) {
    const page = await source.pdf.getPage(number + 1);
    const base = page.getViewport({scale:1});
    const viewport = page.getViewport({scale:1900 / Math.max(base.width, base.height)});
    canvas.width = viewport.width;
    canvas.height = viewport.height;
    await page.render({canvasContext:ctx, viewport}).promise;
    const content = await page.getTextContent();
    for (const item of content.items) {
      if (!item.str?.trim()) continue;
      const [a,b,c,d,x,y] = pdfjsLib.Util.transform(viewport.transform,item.transform);
      const h = Math.hypot(c,d);
      const prev = lines.at(-1);
      if (prev && Math.abs(prev.y1-y-h*.18)<h*.3 && x>=prev.x1-h*.3 && x-prev.x1<h) {
        prev.text += (x-prev.x1 > h*.12 ? ' ' : '') + item.str;
        prev.x1 = x + item.width*viewport.scale;
      } else {
        lines.push({text:item.str,x0:x,y0:y-h,x1:x+item.width*viewport.scale,y1:y+h*.18});
      }
    }
    page.cleanup();
  } else {
    const image = await createImageBitmap(source.file);
    const scale = Math.min(2,1900/Math.max(image.width,image.height));
    canvas.width = image.width*scale;
    canvas.height = image.height*scale;
    ctx.fillStyle='white';
    ctx.fillRect(0,0,canvas.width,canvas.height);
    ctx.drawImage(image,0,0,canvas.width,canvas.height);
    image.close();
  }
  const english = line => /[a-z]/i.test(line.text);
  if (!lines.some(english)) lines = await recognize(canvas);
  return {canvas,lines:lines.filter(english)};
}

// Label connected light areas at half resolution. Ignore the page background.
function bubbleGroups({canvas,lines},mode) {
  if (mode === '普通' || !lines.length) return lines;
  const w = Math.floor(canvas.width/2), h = Math.floor(canvas.height/2);
  const pixels = canvas.getContext('2d').getImageData(0,0,canvas.width,canvas.height).data;
  const labels = new Int32Array(w*h);
  const threshold = mode==='气泡' ? 172 : 205;
  for(let i=0;i<labels.length;i++) {
    const p = 8*(Math.floor(i/w)*canvas.width+i%w);
    if(Math.min(pixels[p],pixels[p+1],pixels[p+2])<threshold) labels[i]=-1;
  }
  const stack = new Int32Array(w*h);
  const regions = new Map();
  let id=0;
  for(let start=0;start<labels.length;start++) {
    if(labels[start]) continue;
    labels[start]=++id;
    stack[0]=start;
    let size=1,left=w,right=0,top=h,bottom=0;
    function add(p) {
      if(labels[p]===0) { labels[p]=id; stack[size++]=p; }
    }
    for(let j=0;j<size;j++) {
      const p=stack[j], x=p%w, y=Math.floor(p/w);
      left=Math.min(left,x); right=Math.max(right,x);
      top=Math.min(top,y); bottom=Math.max(bottom,y);
      if(x) add(p-1);
      if(x<w-1) add(p+1);
      add(p+w); add(p-w);
    }
    if(size>200 && size<w*h*.36 && left>0 && right<w-1 && top>0 && bottom<h-1)
      regions.set(id,{x0:left*2,x1:right*2,y0:top*2,y1:bottom*2});
  }
  const result=[], groups=new Map();
  for(const line of lines) {
    const votes=new Map();
    for(let y=Math.floor(line.y0/2);y<=line.y1/2;y+=2) {
      for(let x=Math.floor(line.x0/2);x<=line.x1/2;x+=2) {
        const label=labels[y*w+x];
        if(regions.has(label)) votes.set(label,(votes.get(label)||0)+1);
      }
    }
    const label=[...votes.keys()].sort((a,b)=>votes.get(b)-votes.get(a))[0];
    const box=regions.get(label);
    if(!box || box.x1-box.x0 < (line.x1-line.x0)*.9) {result.push(line);continue}
    if(!groups.has(label)) {
      const group={...box,text:''};
      groups.set(label,group);
      result.push(group);
    }
    const group=groups.get(label);
    group.text=(group.text+' '+line.text).trim();
  }
  return result;
}


