# VNIX Cloud Clipper Server

Mini-servidor gratuito para cortar apenas o trecho escolhido (5s a 180s) de lives/VODs (Twitch, Kick, etc.) antes de enviar para o celular, evitando baixar arquivos de 20 GB no aparelho.

## Como publicar pelo celular usando seu GitHub (Render)

1. Faça o **Push** do projeto no AI Studio para o seu repositório no GitHub.
2. No navegador do celular, entre em **https://render.com** e faça login com seu **GitHub**.
3. Toque em **New +** -> **Blueprint** (ou **Web Service**):
   - Se usar **Blueprint**, escolha o repositório do VNIX Clipador: o `cloud-clipper-server/render.yaml` já configura tudo sozinho.
   - Se usar **Web Service**, escolha o repositório, coloque **Root Directory** = `cloud-clipper-server`, **Runtime** = `Docker` e **Plan** = `Free`.
4. (Opcional recomendado) Em **Environment Variables**, crie `CLIPPER_API_TOKEN` com uma senha sua para só você poder usar o servidor.
5. Quando terminar o deploy, copie o endereço `https://seu-servico.onrender.com` e cole no app **VNIX Clipador** em **Importar -> Clipe da Nuvem** (ou **Ajustes**).

> Observação: o plano gratuito do Render entra em repouso quando fica sem uso; na primeira requisição após algum tempo parado, pode levar ~30-50s para acordar.
