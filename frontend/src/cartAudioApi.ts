import {authorizedFetch} from './api';

export type AudioCapability = {enabled:boolean;mimeTypes:string[];maxDurationSeconds:number;maxBytes:number};

async function read<T>(path:string, init?:RequestInit):Promise<T> {
  const response = await authorizedFetch(path, init, {retryOnUnauthorized:false});
  if (!response.ok) throw new Error('audio');
  return response.json() as Promise<T>;
}

export const cartAudioApi = {
  capability: () => read<AudioCapability>('/api/cart/audio-transcription'),
  transcribe: (blob:Blob, durationSeconds:number, locale:string, signal?:AbortSignal) => {
    const body = new FormData();
    body.set('audio', blob, 'request');
    const query = new URLSearchParams({durationSeconds:String(durationSeconds), locale});
    return read<{text:string}>('/api/cart/audio-transcription?' + query, {method:'POST', body, signal});
  }
};
