import {act,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import PurchaseRequestRecorder from './PurchaseRequestRecorder';

const mocks=vi.hoisted(()=>({capability:vi.fn(),transcribe:vi.fn()}));
vi.mock('../cartAudioApi',()=>({cartAudioApi:mocks}));

class Recorder {
 static isTypeSupported=(type:string)=>type==='audio/mp4';
 state:'inactive'|'recording'='inactive';
 mimeType:string;
 ondataavailable?:(event:{data:Blob})=>void;
 onstop?:()=>void;
 onerror?:()=>void;
 constructor(_stream:MediaStream,options:{mimeType:string}){this.mimeType=options.mimeType;}
 start(){this.state='recording';}
 stop(){this.state='inactive';this.ondataavailable?.({data:new Blob(['voice'],{type:this.mimeType})});this.onstop?.();}
}

beforeEach(()=>{
 vi.resetAllMocks();
 localStorage.setItem('bobuy_locale','zh-CN');
 mocks.capability.mockResolvedValue({enabled:true,mimeTypes:['audio/webm','audio/mp4'],maxDurationSeconds:60,maxBytes:1024});
 Object.defineProperty(globalThis,'MediaRecorder',{configurable:true,value:Recorder});
});

it('records only after a click, releases the microphone, and returns editable text after send',async()=>{
 const stop=vi.fn();
 Object.defineProperty(navigator,'mediaDevices',{configurable:true,value:{getUserMedia:vi.fn().mockResolvedValue({getTracks:()=>[{stop}]})}});
 mocks.transcribe.mockResolvedValue({text:'两箱牛奶'});
 const onTranscript=vi.fn();
 render(<I18nProvider><PurchaseRequestRecorder onTranscript={onTranscript}/></I18nProvider>);
 expect(await screen.findByText(/上传转写/)).toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:/录\s*音/}));
 await waitFor(()=>expect(navigator.mediaDevices.getUserMedia).toHaveBeenCalledWith({audio:true}));
 fireEvent.click(screen.getByRole('button',{name:/停止/}));
 expect(stop).toHaveBeenCalled();
 expect(onTranscript).not.toHaveBeenCalled();
 fireEvent.click(screen.getByRole('button',{name:/发送转写/}));
 await waitFor(()=>expect(onTranscript).toHaveBeenCalledWith('两箱牛奶'));
 expect(mocks.transcribe.mock.calls[0][0].type).toBe('audio/mp4');
});

it('keeps typing available when permission is denied and hides recording when transcription is off',async()=>{
 Object.defineProperty(navigator,'mediaDevices',{configurable:true,value:{getUserMedia:vi.fn().mockRejectedValue(Error('denied'))}});
 const rendered=render(<I18nProvider><PurchaseRequestRecorder onTranscript={vi.fn()}/></I18nProvider>);
 fireEvent.click(await screen.findByRole('button',{name:/录\s*音/}));
 expect(await screen.findByText(/没有获得麦克风权限/)).toBeInTheDocument();
 rendered.unmount();
 mocks.capability.mockResolvedValue({enabled:false,mimeTypes:[],maxDurationSeconds:60,maxBytes:0});
 await act(async()=>{render(<I18nProvider><PurchaseRequestRecorder onTranscript={vi.fn()}/></I18nProvider>);});
 expect(screen.queryByRole('button',{name:/录\s*音/})).not.toBeInTheDocument();
});

it('cancels an in-flight upload and releases the track',async()=>{
 const stop=vi.fn();
 Object.defineProperty(navigator,'mediaDevices',{configurable:true,value:{getUserMedia:vi.fn().mockResolvedValue({getTracks:()=>[{stop}]})}});
 mocks.transcribe.mockImplementation((_blob:Blob,_seconds:number,_locale:string,signal:AbortSignal)=>new Promise((_resolve,reject)=>signal.addEventListener('abort',()=>reject(new DOMException('cancelled','AbortError')))));
 const rendered=render(<I18nProvider><PurchaseRequestRecorder onTranscript={vi.fn()}/></I18nProvider>);
 fireEvent.click(await screen.findByRole('button',{name:/录\s*音/}));
 await waitFor(()=>expect(navigator.mediaDevices.getUserMedia).toHaveBeenCalled());
 fireEvent.click(screen.getByRole('button',{name:/停止/}));
 fireEvent.click(screen.getByRole('button',{name:/发送转写/}));
 const signal=mocks.transcribe.mock.calls[0][3] as AbortSignal;
 fireEvent.click(screen.getByRole('button',{name:'取消录音'}));
 expect(signal.aborted).toBe(true);
 expect(stop).toHaveBeenCalled();
 rendered.unmount();
});
