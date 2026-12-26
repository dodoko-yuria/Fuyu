import 'core-js/stable/url';
import 'core-js/stable/url-search-params';
import './polyfills.js';
import * as cheerio from 'cheerio';
import * as htmlparser2 from 'htmlparser2';
import dayjs from 'dayjs';
import localizedFormat from 'dayjs/plugin/localizedFormat';
import { gcm } from '@noble/ciphers/aes.js';

dayjs.extend(localizedFormat); // плагины зовут .format("LL") / .format("LLL")
globalThis.__libs = { cheerio, htmlparser2, dayjs, gcm };
