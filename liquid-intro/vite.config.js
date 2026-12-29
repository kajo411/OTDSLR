import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
export default defineConfig({plugins:[react()],base:'./',build:{outDir:'../app/src/main/assets/liquid-intro',emptyOutDir:true,sourcemap:false,minify:'esbuild'}})
