INSERT OR IGNORE INTO capabilities VALUES('chat','chat','text','text'),('reason','reasoning','text','text'),('vision','vision','image','text'),('video','video-understanding','video','text'),('audio','audio-understanding','audio','text'),('imagegen','image-generation','text','image');
INSERT OR REPLACE INTO models(model_id,name,family,role,modality,model_path,projector_path) VALUES
('qwen35-08','Qwen3.5 0.8B Q8','Qwen3.5','fast','text','~/llama.cpp/models/Qwen3.5-0.8B-Q8_0.gguf',NULL),
('qwen35-2','Qwen3.5 2B Q4_K_M','Qwen3.5','general','text','~/llama.cpp/models/Qwen3.5-2B-Q4_K_M.gguf',NULL),
('smollm3-3','SmolLM3 3B Q4_K_M','SmolLM3','reason','text','~/llama.cpp/models/SmolLM3-3B-Q4_K_M.gguf',NULL),
('qwen3vl-2','Qwen3-VL 2B Q8','Qwen3-VL','deep-vision','vision','~/SenviaOS/models/vision/Qwen3-VL-2B-Instruct-Q8_0.gguf','~/SenviaOS/models/vision/mmproj-Qwen3-VL-2B-Instruct-Q8_0.gguf'),
('smolvlm2-256','SmolVLM2 256M Video Q8','SmolVLM2','fast-vision-video','vision-video','~/SenviaOS/models/vision/SmolVLM2-256M-Video-Instruct-Q8_0.gguf','~/SenviaOS/models/vision/mmproj-SmolVLM2-256M-Video-Instruct-f16.gguf'),
('lfm2-audio','LFM2 Audio 1.5B Q8','LFM2','audio','audio','~/SenviaOS/models/audio/LFM2-Audio-1.5B-Q8_0.gguf','~/SenviaOS/models/audio/mmproj-LFM2-Audio-1.5B-Q8_0.gguf'),
('sd15','Stable Diffusion 1.5','Stable Diffusion','image-generation','image-generation','~/SenviaOS/models/image-generation/sd-v1-5-pruned-emaonly.safetensors',NULL);
INSERT OR IGNORE INTO model_capabilities VALUES
('qwen35-08','chat',10),('qwen35-2','chat',1),('qwen35-2','reason',10),('smollm3-3','reason',1),('qwen3vl-2','vision',1),('smolvlm2-256','vision',10),('smolvlm2-256','video',1),('lfm2-audio','audio',1),('sd15','imagegen',1);
INSERT OR REPLACE INTO launch_profiles VALUES
('qwen35-08-metal1','qwen35-08',1,4096,NULL,0,0,'127.0.0.1',8080,'[]','candidate'),
('qwen35-2-metal1','qwen35-2',1,4096,NULL,0,0,'127.0.0.1',8080,'[]','candidate'),
('qwen3vl-metal1','qwen3vl-2',1,4096,NULL,0,0,'127.0.0.1',8080,'[]','candidate'),
('smolvlm2-metal1','smolvlm2-256',1,4096,NULL,0,0,'127.0.0.1',8080,'[]','candidate'),
('lfm2-audio-metal1','lfm2-audio',1,4096,NULL,0,0,'127.0.0.1',8080,'[]','candidate');
INSERT OR REPLACE INTO routing_rules(capability_id,preferred_model_id,condition_json,priority) VALUES
('chat','qwen35-2','{}',10),('reason','smollm3-3','{}',10),('vision','qwen3vl-2','{}',10),('video','smolvlm2-256','{}',10),('audio','lfm2-audio','{}',10),('imagegen','sd15','{}',10);
