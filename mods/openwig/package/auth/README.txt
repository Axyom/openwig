OpenWig keeps its access token here (token.txt, created when Bitwig starts, readable only by you).
MCP clients send it as "Authorization: Bearer <token>"; delete token.txt and restart Bitwig for a new one.
