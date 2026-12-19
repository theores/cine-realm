import {gcm} from '@noble/ciphers/aes'
const get = id => document.getElementById(id)
const status = get('status'), button = get('submit'), form = get('form')
const utf = new TextEncoder()
const decode = text => Uint8Array.from(atob(text.replace(/_/g,'/').replace(/-/g,'+')), c => c.charCodeAt(0))
const path = location.pathname
const ticket = path.split('/').pop()
const secret = location.hash.slice(1)
history.replaceState(null,'',path)
const aad = utf.encode('yingjie-lan/login/v1')
function notice(text,ok=false) {
  status.textContent = text
  status.className = ok ? 'ok' : ''
}
async function send(key, data) {
  const nonce = crypto.getRandomValues(new Uint8Array(12))
  const ciphertext = gcm(key,nonce,aad).encrypt(data)
  const body = new Uint8Array(nonce.length + ciphertext.length)
  body.set(nonce)
  body.set(ciphertext,nonce.length)
  const res = await fetch(path,{method:'POST',redirect:'error',cache:'no-store',credentials:'omit',
    headers:{'X-Yingjie-Ticket':ticket,'Content-Type':'application/octet-stream'},body})
  if(res.status!==202) throw Error()
  const bytes = new Uint8Array(await res.arrayBuffer())
  if (bytes.length !== 40) throw Error()
  const receipt = gcm(key,bytes.slice(0,12),aad).decrypt(bytes.slice(12))
  if (!receipt.every((n,i)=>n===nonce[i])) throw Error()
}
try {
  const key = decode(secret)
  if(key.length!==32 || !crypto.getRandomValues) throw Error()
  button.disabled=false
  form.addEventListener('submit',async event => {
    event.preventDefault()
    if(button.disabled) return
    let address = get('site').value.trim()
    try {
      const url = new URL(address.includes('://') ? address : 'https://'+address)
      if (url.protocol!=='https:' || url.username || url.password || url.search || url.hash) throw Error()
      address=url.href
    } catch {notice('请填写 HTTPS 服务器地址，不要附带订阅密钥。');return}
    const name = get('account').value.trim()
    if (!name) {notice('请填写用户名或邮箱。');return}
    button.disabled=true
    button.textContent='正在发送…'
    const data=utf.encode(JSON.stringify({type:'login',server:address,user:name,password:get('password').value}))
    get('password').value=''
    try {
      await send(key,data)
      form.reset()
      form.hidden=true
      notice('电视已收到登录请求，请在电视上查看登录结果。现在可以关闭此页。',true)
    } catch {
      notice('未收到电视确认。请检查电视提示及网络，刷新电视二维码后重新扫码。')
      button.textContent='请重新扫码'
    } finally {
      data.fill(0)
      key.fill(0)
    }
  })
} catch { notice('二维码信息不完整或浏览器不支持，请使用系统浏览器重新扫码。') }
