// Explicitly enabled, narrow restore routes to a disposable loopback fixture.
export async function forwardRestore(req,res,{prefix,upstream,approval,fixtureAdmin,evidence}) {
    if(!req.url.startsWith(prefix+'/sync/restore/v1/')) return false;
    const end=code=>{res.writeHead(code);res.end();return true;};
    const path=req.url.slice(prefix.length), route=path.slice('/sync/restore/v1/'.length);
    const publish=route==='publish',adopt=route==='adopt';
    const get=route==='state'||/^publications\/[a-f0-9]{64}$/.test(route)||/^assets\/[a-f0-9]{64}(?:\/chunks\/[0-9]+)?\?generation=[a-f0-9]{64}$/.test(route);
    if(!((publish||adopt)?req.method==='POST':get&&req.method==='GET')) return end(404);
    if(publish?req.headers.authorization!==approval:!/^Bearer fn-device-v1_[a-f0-9]{64}$/.test(req.headers.authorization??'')) return end(401);
    const chunks=[];let size=0;
    for await(const c of req){size+=c.length;if(size>4096)return end(413);chunks.push(c);}
    if(get&&size)return end(400);
    const base=upstream();if(!/^http:\/\/127\.0\.0\.1:\d+$/.test(base)) throw Error('Loopback required');
    const response=await fetch(base+path,{method:req.method,redirect:'error',signal:AbortSignal.timeout(120000),
        headers:{Authorization:publish?fixtureAdmin:req.headers.authorization,'Content-Type':'application/json'},
        ...(get?{}:{body:Buffer.concat(chunks)})});
    const result=[];let length=0;
    if(response.body)for await(const c of response.body){length+=c.length;if(length>262144)return end(502);result.push(c);}
    evidence.push({route:publish?'publish':adopt?'adopt':route==='state'?'state':route.startsWith('publications/')?'receipt':'baseline',status:response.status});
    res.writeHead(response.status,{'Content-Type':response.headers.get('content-type')??'application/json'});
    res.end(Buffer.concat(result));return true;
}
