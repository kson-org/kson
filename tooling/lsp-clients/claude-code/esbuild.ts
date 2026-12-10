import {build} from 'esbuild';
import {join} from 'path';

await build({
    entryPoints: [join(import.meta.dirname, 'src', 'ksonServerMain.ts')],
    // Not `.js`: under this package's `"type": "module"`, Node would load the CommonJS bundle as an ES module
    outfile: join(import.meta.dirname, 'dist', 'kson-language-server.cjs'),
    bundle: true,
    platform: 'node',
    format: 'cjs',
    minify: true,
    logLevel: 'info',
});
