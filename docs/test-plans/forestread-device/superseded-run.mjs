import {run,options} from './https-run.mjs';
try {await run({...options(process.argv.slice(2)),mixed:true,settings:true,restore:true,supersession:true});}
catch(error) {console.error(error.message);process.exitCode=1;}
