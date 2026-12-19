import { build } from 'esbuild'
import { readFileSync,writeFileSync,mkdirSync } from 'node:fs'
const dir = '../../app/src/main/assets/remote'
mkdirSync(dir,{recursive:true})
const result = await build({ entryPoints:['form.js'], bundle:true, format:'iife', minify:true, write:false, target:'es2020' })
const license = readFileSync('node_modules/@noble/ciphers/LICENSE','utf8')
writeFileSync(dir+'/login.js','/* @noble/ciphers 1.3.0\n'+license+'*/\n'+result.outputFiles[0].text)
