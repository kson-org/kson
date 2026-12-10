import {createConnection} from 'vscode-languageserver/node';
import {startKsonServer} from 'kson-language-server/node';

// Under `--stdio`, console output goes to the client as log messages, so stdout carries only the protocol.
startKsonServer(createConnection());
