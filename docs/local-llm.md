#### Start llama-server
TODO: more detail on installing and running llama-server
```shell
## The example uses gemma-4-12B-it-qat-UD-Q4_K_XL.gguf

## If the model is not available locally
##llama-server -hf unsloth/gemma-4-12B-it-qat-GGUF:UD-Q4_K_XL

## If the model is available
llama-server -m ~/models/gemma-4-12B-it-qat-UD-Q4_K_XL.gguf   
 --alias gemma-4-12B-it-qat-UD-Q4_K_XL
  --host 127.0.0.1 \
  
  --port 8080 \
  --ctx-size 0 \
  -ub 2048 -b 2048 \
  -ngl 99 \
  -fa on \
  -np 1 \
  --jinja \
  --chat-template-kwargs '{"preserve_thinking":true}'
```
