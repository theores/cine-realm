'use strict';
const el = id => document.getElementById(id);
const statusBox = document.querySelector('output');
const images = {};
const fail = message => { throw new Error(message); };
function status(message) {
  statusBox.textContent = message;
  statusBox.scrollIntoView({block:'nearest'});
}
function render() {
  el('label').textContent = el('name').value;
  el('preview').style.setProperty('--accent', el('accent').value);
  el('serverLabel').textContent = el('server').value || '首次启动时连接服务器';
  el('logo').src = images.icon || 'logo.webp';
  el('tv').src = images.banner || el('logo').src;
  el('tv').classList.toggle('custom', !!images.banner);
}
for (const id of ['server','name','accent']) el(id).oninput = render;
for (const key of ['icon','banner']) el(key).onchange = async () => {
  const file = el(key).files[0];
  delete images[key];
  render();
  if (!file) return;
  try {
    if (file.size > 12000000) fail('请使用小于 12 MB 的图片。');
    const bitmap = await createImageBitmap(file);
    const canvas = document.createElement('canvas');
    const w = canvas.width = key === 'icon' ? 384 : 320;
    const h = canvas.height = key === 'icon' ? 384 : 180;
    const scale = Math.max(w / bitmap.width, h / bitmap.height);
    const dw = bitmap.width * scale, dh = bitmap.height * scale;
    const ctx = canvas.getContext('2d');
    ctx.drawImage(bitmap,(w-dw)/2,(h-dh)/2,dw,dh);
    bitmap.close();
    let url;
    for (const quality of [.9,.75,.55,.35,.2]) {
      url = canvas.toDataURL('image/webp',quality);
      if (url.length < 21900) break;
    }
    if (file !== el(key).files[0]) return;
    images[key] = url;
    render();
  } catch (e) { status('无法处理图片，请尝试较小的 PNG 或 JPEG。'); }
};
function config() {
  const obj = {};
  for (const key of ['name','id','accent','server','live','decoder','locked','autoplay','next']) {
    obj[key] = el(key).type === 'checkbox' ? el(key).checked : el(key).value.trim();
  }
  if (!/^[\p{L}\p{N}_][\p{L}\p{N}_ .-]{0,23}$/u.test(obj.name)) fail('请输入 1 到 24 个字的名称，首字符使用文字或数字。');
  if (obj.id && (!/^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*){1,9}$/.test(obj.id) || obj.id === 'com.cinerealm.app')) fail('请输入独立的应用 ID，例如 org.example.cinema。');
  if (obj.locked && !obj.server) fail('请先填写要锁定的服务器。');
  for (const field of ['server','live']) {
    if (!obj[field]) continue;
    const url = new URL(obj[field]);
    if (!['http:','https:'].includes(url.protocol) || url.username || url.password || url.hash || (field === 'server' && url.search)) fail('请检查服务器地址，请勿附带账号或密钥。');
    obj[field] = url.href;
  }
  for (const key in images) obj[key] = images[key].split(',')[1];
  const raw = JSON.stringify(obj);
  if (new Blob([raw]).size > 48000) fail('配置超过 48 KB，请换用更简洁的图片。');
  return raw;
}
el('save').onclick = () => {
  try {
    const link = document.createElement('a');
    link.download = 'cine-realm.json';
    link.href = URL.createObjectURL(new Blob([config()], {type:'application/json'}));
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 2000);
    status('已生成配置，可粘贴到 Actions 的 config 输入框。');
  } catch (e) { status(e.message); }
};
el('run').onclick = async () => {
  try {
    const repo = el('repo').value.trim();
    const version = el('version').value.trim();
    const token = el('token').value.trim();
    el('token').value = '';
    if (!/^[a-z\d-]+\/[a-z\d_-][a-z\d_.-]*$/i.test(repo) || repo.toLowerCase() === 'theores/cine-realm') fail('请填写你自己的 Fork 仓库。');
    if (!/^(0|[1-9]\d{0,3})(\.(0|[1-9]\d{0,2})){2}$/.test(version) || +version.split('.')[0] > 2099) fail('版本格式应为 1.0.0。');
    if (!token) fail('请填写临时令牌，或下载配置手动构建。');
    const inputs = {version, config:config()};
    el('run').disabled = true;
    status('正在提交构建…');
    const result = await fetch('https://api.github.com/repos/'+repo+'/actions/workflows/release.yml/dispatches',{
      method:'POST', redirect:'error', credentials:'omit',
      headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},
      body:JSON.stringify({ref:'main',inputs})
    });
    if (!result.ok) fail('提交失败（'+result.status+'），请检查仓库、main 分支、Actions 状态和令牌权限。');
    status('已提交。');
    const link = document.createElement('a');
    link.href = 'https://github.com/'+repo+'/actions/workflows/release.yml';
    link.textContent = '查看进度和安装包 ↗';
    statusBox.append(link);
  } catch (e) { status(e.message); }
  finally { el('run').disabled = false; }
};
render();
