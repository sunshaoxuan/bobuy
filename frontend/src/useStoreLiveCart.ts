import {useCallback,useEffect,useRef,useState} from 'react';
import {liveCartApi,type LiveCart} from './api';

type Snapshot={identity:string;carts:LiveCart[];ready:boolean;error:string;busy:boolean};

export function useStoreLiveCart(identity:string|undefined,path:string) {
 const [snapshot,setSnapshot]=useState<Snapshot>();
 const state=snapshot?.identity===identity?snapshot:undefined;
 const active=useRef(identity);active.current=identity;
 const pending=useRef<string>();
 const generation=useRef(0);
 const initial=(owner:string):Snapshot=>({identity:owner,carts:[],ready:false,error:'',busy:false});

 const refresh=useCallback(async()=>{
  if(!identity||active.current!==identity)return;
  const current=++generation.current;
  try {
   const carts=await liveCartApi.customer();
   if(active.current!==identity||current!==generation.current)return;
   setSnapshot(prior=>({...(prior?.identity===identity?prior:initial(identity)),carts,ready:true,error:''}));
  } catch(error) {
   if(active.current!==identity||current!==generation.current)return;
   setSnapshot(prior=>({...(prior?.identity===identity?prior:initial(identity)),ready:false,error:(error as Error).message}));
  }
 },[identity]);
 useEffect(()=>{void refresh();},[refresh,path]);
 useEffect(()=>{
  const onFocus=()=>{if(!pending.current)void refresh();};
  window.addEventListener('focus',onFocus);
  return()=>window.removeEventListener('focus',onFocus);
 },[refresh]);

 function accept(cart:LiveCart){
  if(!identity||active.current!==identity)return;
  generation.current++;
  setSnapshot(prior=>{
   const base=prior?.identity===identity?prior:initial(identity);
   const current=base.carts.find(value=>value.id===cart.id);
   if(current&&current.version>cart.version)return base;
   return {...base,carts:[...base.carts.filter(value=>value.id!==cart.id),cart],ready:true,error:''};
  });
 }

 async function mutate(work:()=>Promise<LiveCart>){
  if(!identity||active.current!==identity||pending.current===identity)return false;
  pending.current=identity;
  generation.current++;
  setSnapshot(prior=>({...((prior?.identity===identity&&prior)||initial(identity)),busy:true,error:''}));
  try {
   accept(await work());
   return active.current===identity;
  } catch(error) {
   await refresh();
   if(active.current===identity)setSnapshot(prior=>({...((prior?.identity===identity&&prior)||initial(identity)),error:(error as Error).message}));
   return false;
  } finally {
   if(pending.current===identity)pending.current=undefined;
   if(active.current===identity)setSnapshot(prior=>({...((prior?.identity===identity&&prior)||initial(identity)),busy:false}));
  }
 }

 return {carts:state?.carts??[],ready:state?.ready??false,error:state?.error??'',busy:state?.busy??false,refresh,accept,mutate};
}
