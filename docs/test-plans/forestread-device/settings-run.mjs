// Real native Settings form, real private vault and default-network HTTPS. No app installation.
import {run,options} from './https-run.mjs';
try {await run({...options(process.argv.slice(2)),mixed:true,settings:true});}
catch(error) {console.error(error.message);process.exitCode=1;}
